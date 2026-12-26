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

private val Context.broDataStore: DataStore<Preferences> by preferencesDataStore(name = "bro_prefs")

class BroPreferences(private val context: Context) {
    private object Keys {
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val NATURAL_VOICE_ENABLED = booleanPreferencesKey("natural_voice_enabled")
        val GEMINI_VOICE_NAME = stringPreferencesKey("gemini_voice_name")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val LANGUAGE_MODE = stringPreferencesKey("language_mode")
        val SIMULATE_LOCK_GUARD = booleanPreferencesKey("simulate_lock_guard")
        val HANDS_FREE_WAKE_ENABLED = booleanPreferencesKey("hands_free_wake_enabled")
    }

    val preferencesFlow: Flow<BroPreferencesState> = context.broDataStore.data.map { prefs ->
        val langCode = prefs[Keys.LANGUAGE_MODE] ?: BroLanguage.AUTO.code
        val lang = BroLanguage.entries.firstOrNull { it.code == langCode } ?: BroLanguage.AUTO
        BroPreferencesState(
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: true,
            naturalVoiceEnabled = prefs[Keys.NATURAL_VOICE_ENABLED] ?: true,
            geminiVoiceName = prefs[Keys.GEMINI_VOICE_NAME] ?: "Puck",
            speechRate = (prefs[Keys.SPEECH_RATE] ?: 1.05f).coerceIn(0.75f, 1.5f),
            languageMode = lang,
            simulateLockGuard = prefs[Keys.SIMULATE_LOCK_GUARD] ?: false,
            handsFreeWakeEnabled = prefs[Keys.HANDS_FREE_WAKE_ENABLED] ?: true
        )
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        context.broDataStore.edit { it[Keys.TTS_ENABLED] = enabled }
    }

    suspend fun setNaturalVoiceEnabled(enabled: Boolean) {
        context.broDataStore.edit { it[Keys.NATURAL_VOICE_ENABLED] = enabled }
    }

    suspend fun setGeminiVoiceName(voiceName: String) {
        context.broDataStore.edit { it[Keys.GEMINI_VOICE_NAME] = voiceName }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.broDataStore.edit { it[Keys.SPEECH_RATE] = rate.coerceIn(0.75f, 1.5f) }
    }

    suspend fun setLanguageMode(language: BroLanguage) {
        context.broDataStore.edit { it[Keys.LANGUAGE_MODE] = language.code }
    }

    suspend fun setSimulateLockGuard(enabled: Boolean) {
        context.broDataStore.edit { it[Keys.SIMULATE_LOCK_GUARD] = enabled }
    }

    suspend fun setHandsFreeWakeEnabled(enabled: Boolean) {
        context.broDataStore.edit { it[Keys.HANDS_FREE_WAKE_ENABLED] = enabled }
    }
}
