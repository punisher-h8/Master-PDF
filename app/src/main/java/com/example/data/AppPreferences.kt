package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.masterPdfDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "master_pdf_preferences"
)

enum class AppLanguage {
    EN,
    AR
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class AppStylePalette {
    CRIMSON_EDITORIAL,
    ROYAL_INDIGO,
    EMERALD_ATELIER,
    OBSIDIAN_GOLD
}

enum class AiProvider {
    GEMINI,
    CHATGPT
}

data class AppearanceSettings(
    val language: AppLanguage = AppLanguage.AR,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val stylePalette: AppStylePalette = AppStylePalette.CRIMSON_EDITORIAL,
    val fontScale: Float = 1.0f,
    val soundEffectsEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val touchEffectsEnabled: Boolean = true,
    val biometricLockEnabled: Boolean = false,
    // AI assistant provider. ChatGPT requires the user's own OpenAI API key (stored only
    // on-device, never synced to the cloud profile); Gemini needs no key (Firebase-managed).
    val aiProvider: AiProvider = AiProvider.GEMINI,
    val openAiApiKey: String = "",
    // Optional personal Gemini API key (Google AI Studio). Local only, like the OpenAI key.
    val geminiApiKey: String = ""
)

class AppPreferencesRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("app_language")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val STYLE_PALETTE = stringPreferencesKey("style_palette")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val SOUND_EFFECTS = booleanPreferencesKey("sound_effects_enabled")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback_enabled")
        val TOUCH_EFFECTS = booleanPreferencesKey("touch_effects_enabled")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock_enabled")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val OPENAI_API_KEY = stringPreferencesKey("openai_api_key")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
    }

    val settingsFlow: Flow<AppearanceSettings> = context.masterPdfDataStore.data.map { prefs ->
        val lang = AppLanguage.entries.firstOrNull { it.name == prefs[Keys.LANGUAGE] } ?: AppLanguage.AR
        val mode = ThemeMode.entries.firstOrNull { it.name == prefs[Keys.THEME_MODE] } ?: ThemeMode.SYSTEM
        val palette = AppStylePalette.entries.firstOrNull { it.name == prefs[Keys.STYLE_PALETTE] }
            ?: AppStylePalette.CRIMSON_EDITORIAL
        val scale = (prefs[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.85f, 1.35f)
        AppearanceSettings(
            language = lang,
            themeMode = mode,
            stylePalette = palette,
            fontScale = scale,
            soundEffectsEnabled = prefs[Keys.SOUND_EFFECTS] ?: true,
            hapticFeedbackEnabled = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            touchEffectsEnabled = prefs[Keys.TOUCH_EFFECTS] ?: true,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            aiProvider = AiProvider.entries.firstOrNull { it.name == prefs[Keys.AI_PROVIDER] }
                ?: AiProvider.GEMINI,
            openAiApiKey = prefs[Keys.OPENAI_API_KEY] ?: "",
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: ""
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.masterPdfDataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.masterPdfDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setStylePalette(palette: AppStylePalette) {
        context.masterPdfDataStore.edit { it[Keys.STYLE_PALETTE] = palette.name }
    }

    suspend fun setFontScale(scale: Float) {
        val clamped = scale.coerceIn(0.85f, 1.35f)
        context.masterPdfDataStore.edit { it[Keys.FONT_SCALE] = clamped }
    }

    suspend fun setSoundEffectsEnabled(enabled: Boolean) {
        context.masterPdfDataStore.edit { it[Keys.SOUND_EFFECTS] = enabled }
    }

    suspend fun setHapticFeedbackEnabled(enabled: Boolean) {
        context.masterPdfDataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun setTouchEffectsEnabled(enabled: Boolean) {
        context.masterPdfDataStore.edit { it[Keys.TOUCH_EFFECTS] = enabled }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.masterPdfDataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setAiProvider(provider: AiProvider) {
        context.masterPdfDataStore.edit { it[Keys.AI_PROVIDER] = provider.name }
    }

    /** Stored only in local on-device DataStore; never uploaded to the cloud profile. */
    suspend fun setOpenAiApiKey(key: String) {
        context.masterPdfDataStore.edit { it[Keys.OPENAI_API_KEY] = key.trim() }
    }

    /** Stored only in local on-device DataStore; never uploaded to the cloud profile. */
    suspend fun setGeminiApiKey(key: String) {
        context.masterPdfDataStore.edit { it[Keys.GEMINI_API_KEY] = key.trim() }
    }

    suspend fun applyCloudSettings(language: AppLanguage, themeMode: ThemeMode, palette: AppStylePalette) {
        context.masterPdfDataStore.edit {
            it[Keys.LANGUAGE] = language.name
            it[Keys.THEME_MODE] = themeMode.name
            it[Keys.STYLE_PALETTE] = palette.name
        }
    }
}
