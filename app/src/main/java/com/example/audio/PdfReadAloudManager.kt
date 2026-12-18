package com.example.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

private const val TAG = "PdfReadAloudManager"

data class ReadAloudState(
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val speechRate: Float = 1.0f,
    val chunks: List<String> = emptyList(),
    val currentChunkIndex: Int = 0,
    val activeLabel: String = "",
    val error: String? = null
)

/**
 * Lifecycle-safe Android TextToSpeech manager supporting bilingual Arabic & English narration
 * with paragraph chunking, next/previous skipping, and adjustable speed.
 */
class PdfReadAloudManager(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var pendingText: String? = null
    private var pendingLanguage: AppLanguage = AppLanguage.AR
    private var pendingLabel: String = ""

    private val _state = MutableStateFlow(ReadAloudState())
    val state: StateFlow<ReadAloudState> = _state.asStateFlow()

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureListener()
                _state.update { it.copy(isReady = true, error = null) }
                pendingText?.let { queued ->
                    val lang = pendingLanguage
                    val label = pendingLabel
                    pendingText = null
                    speakText(queued, lang, label)
                }
            } else {
                Log.w(TAG, "TextToSpeech init failed with status=$status")
                _state.update {
                    it.copy(
                        isReady = false,
                        isPlaying = false,
                        error = "Voice engine unavailable (status $status)"
                    )
                }
            }
        }
    }

    private fun configureListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _state.update { it.copy(isPlaying = true, error = null) }
            }

            override fun onDone(utteranceId: String?) {
                val current = _state.value
                val nextIdx = current.currentChunkIndex + 1
                if (current.isPlaying && nextIdx < current.chunks.size) {
                    _state.update { it.copy(currentChunkIndex = nextIdx) }
                    speakChunk(nextIdx)
                } else {
                    _state.update { it.copy(isPlaying = false) }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _state.update { it.copy(isPlaying = false) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.w(TAG, "TTS utterance error code=$errorCode")
                _state.update { it.copy(isPlaying = false) }
            }
        })
    }

    fun speakText(text: String, preferredLanguage: AppLanguage, label: String = "") {
        val cleaned = text
            .replace(Regex("[#*`_]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return

        if (!_state.value.isReady) {
            pendingText = cleaned
            pendingLanguage = preferredLanguage
            pendingLabel = label
            return
        }

        val chunks = splitIntoChunks(cleaned)
        if (chunks.isEmpty()) return

        selectLocaleForText(cleaned, preferredLanguage)
        _state.update {
            it.copy(
                chunks = chunks,
                currentChunkIndex = 0,
                activeLabel = label,
                isPlaying = true,
                error = null
            )
        }
        speakChunk(0)
    }

    fun togglePlayPause() {
        val current = _state.value
        if (current.chunks.isEmpty()) return
        if (current.isPlaying) {
            tts?.stop()
            _state.update { it.copy(isPlaying = false) }
        } else {
            val idx = current.currentChunkIndex.coerceIn(0, current.chunks.lastIndex)
            _state.update { it.copy(isPlaying = true) }
            speakChunk(idx)
        }
    }

    fun skipNext() {
        val current = _state.value
        if (current.chunks.isEmpty()) return
        val next = (current.currentChunkIndex + 1).coerceAtMost(current.chunks.lastIndex)
        _state.update { it.copy(currentChunkIndex = next, isPlaying = true) }
        speakChunk(next)
    }

    fun skipPrevious() {
        val current = _state.value
        if (current.chunks.isEmpty()) return
        val prev = (current.currentChunkIndex - 1).coerceAtLeast(0)
        _state.update { it.copy(currentChunkIndex = prev, isPlaying = true) }
        speakChunk(prev)
    }

    fun cycleSpeechRate() {
        val rates = listOf(0.85f, 1.0f, 1.25f, 1.5f)
        val currentIdx = rates.indexOfFirst { kotlin.math.abs(it - _state.value.speechRate) < 0.05f }
        val nextRate = rates[(currentIdx + 1) % rates.size]
        _state.update { it.copy(speechRate = nextRate) }
        tts?.setSpeechRate(nextRate)
        if (_state.value.isPlaying && _state.value.chunks.isNotEmpty()) {
            speakChunk(_state.value.currentChunkIndex)
        }
    }

    fun stop() {
        pendingText = null
        tts?.stop()
        _state.update { it.copy(isPlaying = false) }
    }

    fun shutdown() {
        pendingText = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    private fun speakChunk(index: Int) {
        val chunks = _state.value.chunks
        if (index !in chunks.indices) return
        val engine = tts ?: return
        engine.setSpeechRate(_state.value.speechRate)
        engine.speak(chunks[index], TextToSpeech.QUEUE_FLUSH, null, "master_pdf_chunk_$index")
    }

    private fun selectLocaleForText(text: String, preferredLanguage: AppLanguage) {
        val engine = tts ?: return
        val arabicChars = text.count { it in '\u0600'..'\u06FF' }
        val targetLocale = when {
            arabicChars > text.length * 0.15 -> Locale("ar")
            preferredLanguage == AppLanguage.AR && arabicChars > 0 -> Locale("ar")
            else -> Locale.US
        }
        val res = engine.setLanguage(targetLocale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.getDefault())
        }
    }

    private fun splitIntoChunks(text: String, maxChunkChars: Int = 360): List<String> {
        val sentences = text.split(Regex("(?<=[.!؟?\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val result = mutableListOf<String>()
        val buffer = StringBuilder()
        for (sentence in sentences) {
            if (sentence.length > maxChunkChars) {
                if (buffer.isNotEmpty()) {
                    result.add(buffer.toString().trim())
                    buffer.clear()
                }
                var start = 0
                while (start < sentence.length) {
                    val end = (start + maxChunkChars).coerceAtMost(sentence.length)
                    result.add(sentence.substring(start, end).trim())
                    start = end
                }
            } else if (buffer.length + sentence.length + 1 > maxChunkChars) {
                result.add(buffer.toString().trim())
                buffer.clear()
                buffer.append(sentence)
            } else {
                if (buffer.isNotEmpty()) buffer.append(' ')
                buffer.append(sentence)
            }
        }
        if (buffer.isNotEmpty()) {
            result.add(buffer.toString().trim())
        }
        return result
    }
}
