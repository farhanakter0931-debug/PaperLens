package com.paperlens.app.data.storage

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.paperlens.app.BuildConfig
import com.paperlens.app.data.model.AiProvider
import com.paperlens.app.data.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "paperlens_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val API_KEY = stringPreferencesKey("gemini_api_key")
        val MODEL_NAME = stringPreferencesKey("gemini_model_name")
        val KEEP_HIGHLIGHTS = booleanPreferencesKey("keep_highlights_visible")
        val HIGHLIGHT_OPACITY = floatPreferencesKey("highlight_opacity")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val storedKey = prefs[Keys.API_KEY].orEmpty().trim()
        val effectiveKey = storedKey.ifEmpty { BuildConfig.GEMINI_API_KEY.trim() }
        val defaultProvider = if (BuildConfig.FIREBASE_CONFIGURED || effectiveKey.isBlank()) {
            AiProvider.FIREBASE
        } else {
            AiProvider.DIRECT_API
        }
        val provider = prefs[Keys.AI_PROVIDER]?.let { raw ->
            try {
                AiProvider.valueOf(raw)
            } catch (_: IllegalArgumentException) {
                defaultProvider
            }
        } ?: defaultProvider

        val model = prefs[Keys.MODEL_NAME].orEmpty().trim()
            .ifEmpty { AppSettings.DEFAULT_MODEL_NAME }

        AppSettings(
            aiProvider = provider,
            apiKey = effectiveKey,
            modelName = model,
            keepHighlightsVisible = prefs[Keys.KEEP_HIGHLIGHTS] ?: true,
            highlightOpacity = (prefs[Keys.HIGHLIGHT_OPACITY] ?: 0.36f).coerceIn(0.15f, 0.70f)
        )
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun saveProvider(provider: AiProvider) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.AI_PROVIDER] = provider.name
        }
    }

    suspend fun saveApiKey(apiKey: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.API_KEY] = apiKey.trim()
        }
    }

    suspend fun saveModelName(modelName: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.MODEL_NAME] = modelName.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME }
        }
    }

    suspend fun saveKeepHighlights(keep: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.KEEP_HIGHLIGHTS] = keep
        }
    }

    suspend fun saveHighlightOpacity(opacity: Float) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.HIGHLIGHT_OPACITY] = opacity.coerceIn(0.15f, 0.70f)
        }
    }
}
