package com.paperlens.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.paperlens.app.data.ai.PaperAiService
import com.paperlens.app.data.model.AiProvider
import com.paperlens.app.data.model.AppSettings
import com.paperlens.app.data.storage.PaperStore
import com.paperlens.app.data.storage.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val aiProvider: AiProvider = AiProvider.FIREBASE,
    val isFirebaseConfigured: Boolean = false,
    val apiKeyInput: String = "",
    val modelInput: String = AppSettings.DEFAULT_MODEL_NAME,
    val keepHighlightsVisible: Boolean = true,
    val highlightOpacity: Float = 0.36f,
    val storageBytes: Long = 0L,
    val isTesting: Boolean = false,
    val statusMessage: String? = null,
    val isStatusError: Boolean = false,
    val savedBannerVisible: Boolean = false
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val aiService: PaperAiService,
    private val paperStore: PaperStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(isFirebaseConfigured = aiService.isFirebaseConfigured)
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val current = settingsRepository.settingsFlow.first()
            val bytes = paperStore.totalStorageBytes()
            _uiState.update {
                it.copy(
                    aiProvider = current.aiProvider,
                    isFirebaseConfigured = aiService.isFirebaseConfigured,
                    apiKeyInput = current.apiKey,
                    modelInput = current.modelName,
                    keepHighlightsVisible = current.keepHighlightsVisible,
                    highlightOpacity = current.highlightOpacity,
                    storageBytes = bytes
                )
            }
        }
    }

    fun updateProvider(provider: AiProvider) {
        _uiState.update { it.copy(aiProvider = provider, savedBannerVisible = false, statusMessage = null) }
        viewModelScope.launch { settingsRepository.saveProvider(provider) }
    }

    fun updateApiKey(value: String) {
        _uiState.update { it.copy(apiKeyInput = value, savedBannerVisible = false, statusMessage = null) }
    }

    fun updateModelName(value: String) {
        _uiState.update { it.copy(modelInput = value, savedBannerVisible = false, statusMessage = null) }
    }

    fun updateKeepHighlights(value: Boolean) {
        _uiState.update { it.copy(keepHighlightsVisible = value) }
        viewModelScope.launch { settingsRepository.saveKeepHighlights(value) }
    }

    fun updateHighlightOpacity(value: Float) {
        _uiState.update { it.copy(highlightOpacity = value) }
        viewModelScope.launch { settingsRepository.saveHighlightOpacity(value) }
    }

    fun saveSettings() {
        val state = _uiState.value
        viewModelScope.launch {
            settingsRepository.saveProvider(state.aiProvider)
            settingsRepository.saveApiKey(state.apiKeyInput)
            settingsRepository.saveModelName(state.modelInput)
            _uiState.update {
                it.copy(
                    savedBannerVisible = true,
                    statusMessage = "Settings saved on this device.",
                    isStatusError = false
                )
            }
        }
    }

    fun clearApiKey() {
        viewModelScope.launch {
            settingsRepository.saveApiKey("")
            _uiState.update {
                it.copy(
                    apiKeyInput = "",
                    statusMessage = "API key cleared.",
                    isStatusError = false
                )
            }
        }
    }

    fun testConnection() {
        val state = _uiState.value
        if (state.isTesting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, statusMessage = null, isStatusError = false) }
            settingsRepository.saveProvider(state.aiProvider)
            settingsRepository.saveApiKey(state.apiKeyInput)
            settingsRepository.saveModelName(state.modelInput)
            val effectiveSettings = AppSettings(
                aiProvider = state.aiProvider,
                apiKey = state.apiKeyInput.trim(),
                modelName = state.modelInput.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME },
                keepHighlightsVisible = state.keepHighlightsVisible,
                highlightOpacity = state.highlightOpacity
            )
            val result = aiService.testConnection(effectiveSettings)
            result.fold(
                onSuccess = { latencyMs ->
                    _uiState.update {
                        it.copy(
                            isTesting = false,
                            statusMessage = "Connected via ${state.aiProvider.displayName} (${effectiveSettings.modelName}) in ${latencyMs} ms.",
                            isStatusError = false
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isTesting = false,
                            statusMessage = error.message ?: "Connection failed.",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val aiService: PaperAiService,
        private val paperStore: PaperStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(settingsRepository, aiService, paperStore) as T
        }
    }
}
