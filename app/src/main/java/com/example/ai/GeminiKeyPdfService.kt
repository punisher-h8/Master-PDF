package com.example.ai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "GeminiKeyPdfService"
private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
private const val CONNECT_TIMEOUT_MS = 20_000
private const val READ_TIMEOUT_MS = 90_000

// Tried in order; the next one is used only if Google reports a model as unavailable.
private val GEMINI_KEY_MODELS = listOf("gemini-flash-latest", "gemini-3.5-flash-lite", "gemini-2.5-flash")

private class GeminiModelUnavailableException(message: String) : Exception(message)

/**
 * Gemini through the user's own Gemini API key (from Google AI Studio) instead of the app's
 * shared Firebase project, so heavy users get their own quota. The key is stored only on the
 * device and sent straight to Google. Prompts and conversation history are shared with the
 * ChatGPT client; only the transport differs.
 */
class GeminiKeyPdfService : OpenAiPdfService() {

    override suspend fun streamChatCompletion(
        apiKey: String,
        turns: List<OpenAiTurn>,
        onChunk: (accumulatedText: String) -> Unit
    ): String {
        if (apiKey.isBlank()) throw OpenAiMissingKeyException()
        var lastError: Exception? = null
        for (model in GEMINI_KEY_MODELS) {
            try {
                return streamWithModel(apiKey, turns, model, onChunk)
            } catch (e: GeminiModelUnavailableException) {
                Log.w(TAG, "Model $model unavailable, trying the next one")
                lastError = e
            }
        }
        throw Exception(lastError?.message ?: "Gemini request failed.")
    }

    private fun buildContents(turns: List<OpenAiTurn>): JSONArray = JSONArray().apply {
        turns.forEach { turn ->
            put(
                JSONObject().apply {
                    put("role", if (turn.role == "assistant") "model" else "user")
                    put(
                        "parts",
                        JSONArray().apply {
                            turn.imagesBase64Jpeg.forEach { b64 ->
                                put(
                                    JSONObject().put(
                                        "inline_data",
                                        JSONObject().put("mime_type", "image/jpeg").put("data", b64)
                                    )
                                )
                            }
                            put(JSONObject().put("text", turn.text))
                        }
                    )
                }
            )
        }
    }

    private fun parseError(body: String, status: Int): String {
        val message = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()
        return message?.takeIf { it.isNotBlank() } ?: "Gemini request failed ($status)."
    }

    private suspend fun streamWithModel(
        apiKey: String,
        turns: List<OpenAiTurn>,
        model: String,
        onChunk: (accumulatedText: String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT)))
            )
            put("contents", buildContents(turns))
            put("generationConfig", JSONObject().put("temperature", 0.4))
        }

        val url = URL("$GEMINI_API_BASE$model:streamGenerateContent?alt=sse")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            // Header, not a query parameter, so the key never appears in URLs or logs.
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("Content-Type", "application/json")
        }

        try {
            connection.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            val status = connection.responseCode
            if (status !in 200..299) {
                val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                Log.e(TAG, "Gemini request failed: $status")
                val message = parseError(errorBody, status)
                if (status == 404) throw GeminiModelUnavailableException(message)
                throw Exception(message)
            }

            val accumulated = StringBuilder()
            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    val parts = runCatching {
                        JSONObject(data)
                            .optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                    }.getOrNull() ?: continue
                    var added = false
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        // Skip thought summaries; only the answer text is shown.
                        if (part.optBoolean("thought", false) || part.isNull("text")) continue
                        val text = part.optString("text")
                        if (text.isNotEmpty()) {
                            accumulated.append(text)
                            added = true
                        }
                    }
                    if (added) onChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        } finally {
            connection.disconnect()
        }
    }
}
