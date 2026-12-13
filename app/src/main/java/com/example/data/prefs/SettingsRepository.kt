package com.example.data.prefs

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

private val Context.labSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "nexus_ai_settings")

data class LabPreferences(
    val darkTheme: Boolean = true,
    val ttsAutoRead: Boolean = false,
    val showContextInspectorStrip: Boolean = true,
    val preferredModelId: String = "gemini-4-hydrogen",
    val freeTierOnly: Boolean = true,
    val crossPlatformSyncUrl: String = "",
    val autoBackgroundSync: Boolean = false,
    val cloudMediaSyncEnabled: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val voiceSpeed: Float = 1.0f,
    val voicePitch: Float = 1.0f,
    val lastSyncWatermarkIso: String = ""
)

class SettingsRepository(private val context: Context) {
    private val appContext = context.applicationContext

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val TTS_AUTO_READ = booleanPreferencesKey("tts_auto_read")
        val SHOW_INSPECTOR = booleanPreferencesKey("show_inspector")
        val PREFERRED_MODEL = stringPreferencesKey("preferred_model")
        val FREE_TIER_ONLY = booleanPreferencesKey("free_tier_only")
        val SYNC_URL = stringPreferencesKey("cross_platform_sync_url")
        val AUTO_SYNC = booleanPreferencesKey("auto_background_sync")
        val CLOUD_MEDIA_SYNC = booleanPreferencesKey("cloud_media_sync_enabled")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val VOICE_SPEED = floatPreferencesKey("voice_speed")
        val VOICE_PITCH = floatPreferencesKey("voice_pitch")
        val SYNC_WATERMARK_ISO = stringPreferencesKey("last_sync_watermark_iso")
    }

    val preferences: Flow<LabPreferences> = appContext.labSettingsDataStore.data.map { prefs ->
        LabPreferences(
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            ttsAutoRead = prefs[Keys.TTS_AUTO_READ] ?: false,
            showContextInspectorStrip = prefs[Keys.SHOW_INSPECTOR] ?: true,
            preferredModelId = prefs[Keys.PREFERRED_MODEL] ?: "gemini-4-hydrogen",
            freeTierOnly = prefs[Keys.FREE_TIER_ONLY] ?: true,
            crossPlatformSyncUrl = prefs[Keys.SYNC_URL] ?: "",
            autoBackgroundSync = prefs[Keys.AUTO_SYNC] ?: false,
            cloudMediaSyncEnabled = prefs[Keys.CLOUD_MEDIA_SYNC] ?: false,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true,
            voiceSpeed = prefs[Keys.VOICE_SPEED] ?: 1.0f,
            voicePitch = prefs[Keys.VOICE_PITCH] ?: 1.0f,
            lastSyncWatermarkIso = prefs[Keys.SYNC_WATERMARK_ISO] ?: ""
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        appContext.labSettingsDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setTtsAutoRead(enabled: Boolean) {
        appContext.labSettingsDataStore.edit { it[Keys.TTS_AUTO_READ] = enabled }
    }

    suspend fun setShowInspector(enabled: Boolean) {
        appContext.labSettingsDataStore.edit { it[Keys.SHOW_INSPECTOR] = enabled }
    }

    suspend fun setPreferredModel(modelId: String) {
        appContext.labSettingsDataStore.edit { it[Keys.PREFERRED_MODEL] = modelId }
    }

    suspend fun setFreeTierOnly(enabled: Boolean) {
        appContext.labSettingsDataStore.edit { it[Keys.FREE_TIER_ONLY] = enabled }
    }

    suspend fun setCrossPlatformSyncUrl(url: String) {
        appContext.labSettingsDataStore.edit { it[Keys.SYNC_URL] = url.trim() }
    }

    suspend fun setAutoBackgroundSync(enabled: Boolean) {
        appContext.labSettingsDataStore.edit { it[Keys.AUTO_SYNC] = enabled }
    }

    suspend fun setCloudMediaSyncEnabled(enabled: Boolean) {
        appContext.labSettingsDataStore.edit { it[Keys.CLOUD_MEDIA_SYNC] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        appContext.labSettingsDataStore.edit { it[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setVoiceParams(speed: Float, pitch: Float) {
        appContext.labSettingsDataStore.edit {
            it[Keys.VOICE_SPEED] = speed.coerceIn(0.5f, 2.0f)
            it[Keys.VOICE_PITCH] = pitch.coerceIn(0.6f, 1.6f)
        }
    }

    suspend fun setLastSyncWatermarkIso(iso: String) {
        appContext.labSettingsDataStore.edit { it[Keys.SYNC_WATERMARK_ISO] = iso.trim() }
    }
}
