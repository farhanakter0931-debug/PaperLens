package com.paperlens.app.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.paperlens.app.data.model.AppSettings
import com.paperlens.app.data.model.PaperDocument
import com.paperlens.app.data.storage.PaperStore
import com.paperlens.app.data.storage.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LibraryUiState(
    val papers: List<PaperDocument> = emptyList(),
    val isLoading: Boolean = true,
    val isImporting: Boolean = false,
    val searchQuery: String = "",
    val errorMessage: String? = null
) {
    val filteredPapers: List<PaperDocument>
        get() {
            val q = searchQuery.trim().lowercase()
            if (q.isEmpty()) return papers
            return papers.filter {
                it.title.lowercase().contains(q) ||
                    it.fileName.lowercase().contains(q) ||
                    it.analysis?.authors?.lowercase()?.contains(q) == true
            }
        }
}

class LibraryViewModel(
    private val paperStore: PaperStore,
    settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val docs = paperStore.listDocuments()
            _uiState.update { it.copy(papers = docs, isLoading = false) }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun importPdf(uri: Uri, onImported: (String) -> Unit) {
        if (_uiState.value.isImporting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, errorMessage = null) }
            try {
                val doc = paperStore.importPdf(uri)
                val docs = paperStore.listDocuments()
                _uiState.update { it.copy(papers = docs, isImporting = false) }
                onImported(doc.id)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImporting = false,
                        errorMessage = e.message ?: "Could not import PDF."
                    )
                }
            }
        }
    }

    fun deletePaper(paperId: String) {
        viewModelScope.launch {
            paperStore.deletePaper(paperId)
            val docs = paperStore.listDocuments()
            _uiState.update { it.copy(papers = docs) }
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    class Factory(
        private val paperStore: PaperStore,
        private val settingsRepository: SettingsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(paperStore, settingsRepository) as T
        }
    }
}
