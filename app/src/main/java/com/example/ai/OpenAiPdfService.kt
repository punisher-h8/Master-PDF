package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "OpenAiPdfService"
private const val OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
private const val DEFAULT_MODEL = "gpt-4o-mini"

// Tried in order if OpenAI reports the default model as unavailable for this key
// (retired, or not enabled on the user's project).
private val FALLBACK_MODELS = listOf("gpt-4.1-mini", "gpt-5-mini")

private class OpenAiModelUnavailableException(message: String) : Exception(message)
private const val CONNECT_TIMEOUT_MS = 20_000
private const val READ_TIMEOUT_MS = 60_000

internal const val SYSTEM_PROMPT =
    "You are Master PDF AI, an accurate bilingual (Arabic & English) document assistant. " +
        "Analyze provided PDF page images or text carefully, answer clearly with clean formatting, " +
        "and respond in the language requested by the user."

/** A single ChatGPT conversation turn kept client-side so follow-up questions retain context. */
data class OpenAiTurn(
    val role: String,
    val text: String,
    val imagesBase64Jpeg: List<String> = emptyList()
)

class OpenAiMissingKeyException : Exception("OpenAI API key is not configured.")

/**
 * Minimal ChatGPT (OpenAI Chat Completions) client mirroring [GeminiPdfService]'s surface so the
 * AI assistant can switch providers. Uses plain HttpURLConnection + org.json (both part of the
 * Android platform) to avoid pulling in a new networking dependency for a single endpoint.
 */
open class OpenAiPdfService {

    fun encodeImagesForHistory(pages: List<Bitmap>): List<String> = pages.map { bitmapToBase64Jpeg(it) }

    private fun bitmapToBase64Jpeg(bitmap: Bitmap, quality: Int = 70): String {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }

    private fun buildMessageContent(text: String, imagesBase64Jpeg: List<String>): JSONArray {
        val parts = JSONArray()
        imagesBase64Jpeg.forEach { b64 ->
            parts.put(
                JSONObject().apply {
                    put("type", "image_url")
                    put(
                        "image_url",
                        JSONObject().apply { put("url", "data:image/jpeg;base64,$b64") }
                    )
                }
            )
        }
        parts.put(JSONObject().apply { put("type", "text"); put("text", text) })
        return parts
    }

    private fun parseOpenAiError(body: String, status: Int): String {
        val message = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()
        return message?.takeIf { it.isNotBlank() } ?: "OpenAI request failed ($status)."
    }

    protected open suspend fun streamChatCompletion(
        apiKey: String,
        turns: List<OpenAiTurn>,
        onChunk: (accumulatedText: String) -> Unit
    ): String {
        var lastError: Exception? = null
        for (model in listOf(DEFAULT_MODEL) + FALLBACK_MODELS) {
            try {
                return streamChatCompletionWithModel(apiKey, turns, model, onChunk)
            } catch (e: OpenAiModelUnavailableException) {
                Log.w(TAG, "Model $model unavailable, trying the next one")
                lastError = e
            }
        }
        throw Exception(lastError?.message ?: "OpenAI request failed.")
    }

    private suspend fun streamChatCompletionWithModel(
        apiKey: String,
        turns: List<OpenAiTurn>,
        model: String,
        onChunk: (accumulatedText: String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw OpenAiMissingKeyException()

        val messages = JSONArray().apply {
            put(JSONObject().apply { put("role", "system"); put("content", SYSTEM_PROMPT) })
            turns.forEach { turn ->
                put(
                    JSONObject().apply {
                        put("role", turn.role)
                        put("content", buildMessageContent(turn.text, turn.imagesBase64Jpeg))
                    }
                )
            }
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("stream", true)
            put("temperature", 0.4)
        }

        val connection = (URL(OPENAI_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
        }

        try {
            connection.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            val status = connection.responseCode
            if (status !in 200..299) {
                val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                Log.e(TAG, "OpenAI request failed: $status")
                val message = parseOpenAiError(errorBody, status)
                if (status == 404 || "model_not_found" in errorBody || "does not exist" in errorBody) {
                    throw OpenAiModelUnavailableException(message)
                }
                throw Exception(message)
            }

            val accumulated = StringBuilder()
            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break
                    val delta = runCatching {
                        val deltaObj = JSONObject(data)
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta")
                        // optString() turns a JSON null into the text "null"; skip it instead.
                        if (deltaObj == null || deltaObj.isNull("content")) null
                        else deltaObj.optString("content")
                    }.getOrNull()
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onChunk(accumulated.toString())
                    }
                }
            }
            accumulated.toString()
        } finally {
            connection.disconnect()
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
        apiKey: String,
        documentTitle: String,
        pages: List<Bitmap>,
        userPrompt: String,
        priorHistory: List<OpenAiTurn>,
        onFirstAndNextChunk: (accumulatedText: String) -> Unit
    ): String {
        val images = if (priorHistory.isEmpty()) encodeImagesForHistory(pages) else emptyList()
        val userTurn = OpenAiTurn(
            role = "user",
            text = if (images.isNotEmpty()) {
                "Attached PDF pages from \"$documentTitle\":\n$userPrompt"
            } else {
                userPrompt
            },
            imagesBase64Jpeg = images
        )
        return streamChatCompletion(
            apiKey = apiKey,
            turns = priorHistory + userTurn,
            onChunk = onFirstAndNextChunk
        )
    }

    suspend fun streamDocumentDraft(
        apiKey: String,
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
        return streamChatCompletion(
            apiKey = apiKey,
            turns = listOf(OpenAiTurn(role = "user", text = prompt)),
            onChunk = onChunk
        )
    }
}
