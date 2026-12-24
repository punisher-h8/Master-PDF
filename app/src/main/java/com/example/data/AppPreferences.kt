package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.drive.DriveProblem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray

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

/**
 * The pairing with a PC. Its token is a secret: it stays in this DataStore, which is excluded from
 * backups, and is never part of [AppearanceSettings] or the cloud profile.
 */
data class PcLink(
    val pcName: String,
    val fingerprintHex: String,
    val deviceToken: String,
    val port: Int,
    val qrHosts: List<String>,
    val lastHost: String?,
    /** The user's own switch. */
    val enabled: Boolean,
    val pairedAt: Long,
    /** The PC no longer accepts the token. Only pairing again helps, whatever [enabled] says. */
    val revoked: Boolean = false
) {
    /** Whether to sync at all. */
    val isActive: Boolean get() = enabled && !revoked

    // The token must not end up in a log or a crash report.
    override fun toString() =
        "PcLink(pcName=$pcName, port=$port, qrHosts=$qrHosts, lastHost=$lastHost, enabled=$enabled, revoked=$revoked, token=<redacted>)"
}

/** One user's PDF backup to Drive. */
data class DriveBackupSettings(
    /** The user's switch. Null if it was never touched on this phone. */
    val enabled: Boolean? = null,
    val lastBackupAt: Long? = null,
    val problem: DriveProblem? = null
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
        val PC_NAME = stringPreferencesKey("pc_link_name")
        val PC_FINGERPRINT = stringPreferencesKey("pc_link_fingerprint")
        val PC_TOKEN = stringPreferencesKey("pc_link_token")
        val PC_PORT = intPreferencesKey("pc_link_port")
        val PC_QR_HOSTS = stringPreferencesKey("pc_link_qr_hosts")
        val PC_LAST_HOST = stringPreferencesKey("pc_link_last_host")
        val PC_ENABLED = booleanPreferencesKey("pc_link_enabled")
        val PC_PAIRED_AT = longPreferencesKey("pc_link_paired_at")
        val PC_REVOKED = booleanPreferencesKey("pc_link_revoked")
        val PC_LAST_SYNC = longPreferencesKey("pc_link_last_sync")
        val OLD_UPLOADS_CANCELLED = booleanPreferencesKey("firebase_uploads_cancelled")

        // Per user, by Firebase uid.
        fun driveEnabled(uid: String) = booleanPreferencesKey("drive_backup_enabled_$uid")
        fun driveLastBackup(uid: String) = longPreferencesKey("drive_backup_last_$uid")
        fun driveProblem(uid: String) = stringPreferencesKey("drive_backup_problem_$uid")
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

    /** Null while no PC is paired. */
    val pcLinkFlow: Flow<PcLink?> = context.masterPdfDataStore.data.map { prefs ->
        val token = prefs[Keys.PC_TOKEN] ?: return@map null
        val hosts = JSONArray(prefs[Keys.PC_QR_HOSTS] ?: "[]")
        PcLink(
            pcName = prefs[Keys.PC_NAME] ?: "",
            fingerprintHex = prefs[Keys.PC_FINGERPRINT] ?: return@map null,
            deviceToken = token,
            port = prefs[Keys.PC_PORT] ?: return@map null,
            qrHosts = List(hosts.length()) { hosts.getString(it) },
            lastHost = prefs[Keys.PC_LAST_HOST],
            enabled = prefs[Keys.PC_ENABLED] ?: false,
            pairedAt = prefs[Keys.PC_PAIRED_AT] ?: 0L,
            revoked = prefs[Keys.PC_REVOKED] ?: false
        )
    }.distinctUntilChanged()

    /** When a pass last reached the paired PC. */
    val pcLastSyncFlow: Flow<Long?> =
        context.masterPdfDataStore.data.map { it[Keys.PC_LAST_SYNC] }.distinctUntilChanged()

    /** Does nothing if another pairing is stored by now. */
    suspend fun setPcLastSync(deviceToken: String, at: Long) {
        context.masterPdfDataStore.edit { if (it[Keys.PC_TOKEN] == deviceToken) it[Keys.PC_LAST_SYNC] = at }
    }

    /** Saves the pairing, or forgets it when [link] is null. */
    suspend fun setPcLink(link: PcLink?) {
        context.masterPdfDataStore.edit { prefs ->
            // A time from an earlier pairing says nothing about this one.
            if (link?.deviceToken != prefs[Keys.PC_TOKEN]) prefs.remove(Keys.PC_LAST_SYNC)
            if (link == null) {
                prefs.remove(Keys.PC_NAME)
                prefs.remove(Keys.PC_FINGERPRINT)
                prefs.remove(Keys.PC_TOKEN)
                prefs.remove(Keys.PC_PORT)
                prefs.remove(Keys.PC_QR_HOSTS)
                prefs.remove(Keys.PC_LAST_HOST)
                prefs.remove(Keys.PC_ENABLED)
                prefs.remove(Keys.PC_PAIRED_AT)
                prefs.remove(Keys.PC_REVOKED)
            } else {
                prefs[Keys.PC_NAME] = link.pcName
                prefs[Keys.PC_FINGERPRINT] = link.fingerprintHex
                prefs[Keys.PC_TOKEN] = link.deviceToken
                prefs[Keys.PC_PORT] = link.port
                prefs[Keys.PC_QR_HOSTS] = JSONArray(link.qrHosts).toString()
                if (link.lastHost == null) prefs.remove(Keys.PC_LAST_HOST) else prefs[Keys.PC_LAST_HOST] = link.lastHost
                prefs[Keys.PC_ENABLED] = link.enabled
                prefs[Keys.PC_PAIRED_AT] = link.pairedAt
                prefs[Keys.PC_REVOKED] = link.revoked
            }
        }
    }

    /**
     * Where the PC with this fingerprint last answered. Its port changes when the usual one is taken.
     * Does nothing if that PC is no longer the paired one.
     */
    suspend fun setPcLastEndpoint(fingerprintHex: String, host: String, port: Int) {
        context.masterPdfDataStore.edit {
            if (it[Keys.PC_TOKEN] != null && it[Keys.PC_FINGERPRINT] == fingerprintHex) {
                it[Keys.PC_LAST_HOST] = host
                it[Keys.PC_PORT] = port
            }
        }
    }

    /** The PC answered that it does not know this token. Does nothing if another one is stored by now. */
    suspend fun setPcRevoked(deviceToken: String) {
        context.masterPdfDataStore.edit { if (it[Keys.PC_TOKEN] == deviceToken) it[Keys.PC_REVOKED] = true }
    }

    suspend fun setPcSyncEnabled(enabled: Boolean) {
        context.masterPdfDataStore.edit { if (it[Keys.PC_TOKEN] != null) it[Keys.PC_ENABLED] = enabled }
    }

    fun driveBackupFlow(uid: String): Flow<DriveBackupSettings> = context.masterPdfDataStore.data.map { prefs ->
        DriveBackupSettings(
            enabled = prefs[Keys.driveEnabled(uid)],
            lastBackupAt = prefs[Keys.driveLastBackup(uid)],
            problem = DriveProblem.entries.firstOrNull { it.name == prefs[Keys.driveProblem(uid)] }
        )
    }.distinctUntilChanged()

    /** What went wrong before says nothing about the time after the switch. */
    suspend fun setDriveBackupEnabled(uid: String, enabled: Boolean) {
        context.masterPdfDataStore.edit {
            it[Keys.driveEnabled(uid)] = enabled
            it.remove(Keys.driveProblem(uid))
        }
    }

    suspend fun setDriveLastBackup(uid: String, at: Long) {
        context.masterPdfDataStore.edit { it[Keys.driveLastBackup(uid)] = at }
    }

    suspend fun setDriveProblem(uid: String, problem: DriveProblem?) {
        context.masterPdfDataStore.edit {
            if (problem == null) it.remove(Keys.driveProblem(uid)) else it[Keys.driveProblem(uid)] = problem.name
        }
    }

    internal suspend fun clearDriveBackup(uid: String) {
        context.masterPdfDataStore.edit {
            it.remove(Keys.driveEnabled(uid))
            it.remove(Keys.driveLastBackup(uid))
            it.remove(Keys.driveProblem(uid))
        }
    }

    /** Whether the uploads that versions up to 1.1.0 queued for Firebase Storage were cancelled. */
    suspend fun oldUploadsCancelled(): Boolean =
        context.masterPdfDataStore.data.first()[Keys.OLD_UPLOADS_CANCELLED] ?: false

    suspend fun setOldUploadsCancelled() {
        context.masterPdfDataStore.edit { it[Keys.OLD_UPLOADS_CANCELLED] = true }
    }

    internal suspend fun resetOldUploadsCancelled() {
        context.masterPdfDataStore.edit { it.remove(Keys.OLD_UPLOADS_CANCELLED) }
    }
}
