package com.paperlens.app.ui.viewmodel

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.paperlens.app.data.ai.PaperAiService
import com.paperlens.app.data.model.AppSettings
import com.paperlens.app.data.model.ChatMessage
import com.paperlens.app.data.model.HighlightCategory
import com.paperlens.app.data.model.HighlightSpan
import com.paperlens.app.data.model.IndexedPaper
import com.paperlens.app.data.model.PaperAnalysis
import com.paperlens.app.data.model.PaperDocument
import com.paperlens.app.data.model.SourceEvidence
import com.paperlens.app.data.pdf.HighlightMatcher
import com.paperlens.app.data.pdf.PdfPageRenderer
import com.paperlens.app.data.storage.PaperStore
import com.paperlens.app.data.storage.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class ReaderTab(val label: String) {
    READ("Read PDF"),
    BRIEF("Brief"),
    ASK("Ask AI")
}

data class ReaderUiState(
    val isLoadingPaper: Boolean = true,
    val document: PaperDocument? = null,
    val pageCount: Int = 0,
    val currentPageIndex: Int = 0,
    val currentTab: ReaderTab = ReaderTab.READ,
    val isAnalyzing: Boolean = false,
    val isAsking: Boolean = false,
    val analysisError: String? = null,
    val loadError: String? = null,
    val allHighlights: List<HighlightSpan> = emptyList(),
    val activeFocusSpans: List<HighlightSpan> = emptyList(),
    val activeFocusIndex: Int = 0,
    val focusContextLabel: String = "",
    val showAllHighlights: Boolean = true,
    val questionDraft: String = "",
    val snackMessage: String? = null
) {
    val activeFocusSpan: HighlightSpan?
        get() = activeFocusSpans.getOrNull(activeFocusIndex)

    /** Highlights that should be drawn on [pageIndex]. */
    fun highlightsForPage(pageIndex: Int): List<HighlightSpan> {
        val focusOnPage = activeFocusSpans.filter { it.pageIndex == pageIndex }
        if (!showAllHighlights) return focusOnPage

        val base = allHighlights.filter { it.pageIndex == pageIndex }
        val existingIds = base.map { it.id }.toSet()
        return base + focusOnPage.filterNot { it.id in existingIds }
    }
}

class ReaderViewModel(
    private val paperId: String,
    private val paperStore: PaperStore,
    private val aiService: PaperAiService,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    val isFirebaseConfigured: Boolean
        get() = aiService.isFirebaseConfigured

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private var indexedPaper: IndexedPaper? = null
    private var pageRenderer: PdfPageRenderer? = null

    init {
        loadPaper()
    }

    private fun loadPaper() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPaper = true, loadError = null) }
            val doc = paperStore.getDocument(paperId)
            val pdfFile = paperStore.pdfFileFor(paperId)
            if (doc == null || !pdfFile.exists()) {
                _uiState.update {
                    it.copy(
                        isLoadingPaper = false,
                        loadError = "This PDF could not be found on your device."
                    )
                }
                return@launch
            }

            paperStore.touchLastOpened(paperId)
            val renderer = PdfPageRenderer(pdfFile)
            pageRenderer?.close()
            pageRenderer = renderer

            val index = try {
                paperStore.loadIndex(paperId)
            } catch (e: Exception) {
                null
            }
            indexedPaper = index

            val initialHighlights = buildAllHighlights(doc)
            val currentSettings = settingsRepository.getSettings()
            _uiState.update {
                it.copy(
                    isLoadingPaper = false,
                    document = doc,
                    pageCount = renderer.pageCount.coerceAtLeast(doc.pageCount),
                    allHighlights = initialHighlights,
                    showAllHighlights = currentSettings.keepHighlightsVisible
                )
            }
        }
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        return pageRenderer?.renderPage(pageIndex, targetWidthPx)
    }

    fun selectTab(tab: ReaderTab) {
        _uiState.update { it.copy(currentTab = tab) }
    }

    fun setCurrentPage(pageIndex: Int) {
        val maxIdx = (_uiState.value.pageCount - 1).coerceAtLeast(0)
        val clamped = pageIndex.coerceIn(0, maxIdx)
        if (clamped != _uiState.value.currentPageIndex) {
            _uiState.update { it.copy(currentPageIndex = clamped) }
        }
    }

    fun toggleAllHighlights() {
        val next = !_uiState.value.showAllHighlights
        _uiState.update { it.copy(showAllHighlights = next) }
        viewModelScope.launch { settingsRepository.saveKeepHighlights(next) }
    }

    fun clearFocusHighlight() {
        _uiState.update {
            it.copy(
                activeFocusSpans = emptyList(),
                activeFocusIndex = 0,
                focusContextLabel = ""
            )
        }
    }

    fun stepFocusHighlight(delta: Int) {
        val state = _uiState.value
        if (state.activeFocusSpans.isEmpty()) return
        val nextIdx = (state.activeFocusIndex + delta + state.activeFocusSpans.size) % state.activeFocusSpans.size
        val target = state.activeFocusSpans[nextIdx]
        _uiState.update {
            it.copy(
                activeFocusIndex = nextIdx,
                currentPageIndex = target.pageIndex,
                currentTab = ReaderTab.READ
            )
        }
    }

    fun jumpToEvidence(
        evidence: SourceEvidence,
        category: HighlightCategory,
        contextLabel: String,
        group: List<SourceEvidence> = listOf(evidence)
    ) {
        val index = indexedPaper
        fun toSpan(ev: SourceEvidence): HighlightSpan {
            var resolvedPage = ev.resolvedPageIndex
            var rects = ev.rects
            var score = ev.matchScore
            if (rects.isEmpty() && index != null) {
                val matched = HighlightMatcher.findQuote(index, ev.quote, ev.page)
                if (matched != null) {
                    resolvedPage = matched.pageIndex
                    rects = matched.rects
                    score = matched.score
                }
            }
            return HighlightSpan(
                id = ev.id,
                pageIndex = resolvedPage.coerceIn(0, (_uiState.value.pageCount - 1).coerceAtLeast(0)),
                quote = ev.quote,
                section = ev.section,
                label = category.displayName,
                whyRelevant = ev.whyRelevant,
                category = category,
                rects = rects,
                matchScore = score
            )
        }

        val spans = group.map { toSpan(it) }
        val startIndex = spans.indexOfFirst { it.id == evidence.id }.coerceAtLeast(0)
        val targetPage = spans.getOrNull(startIndex)?.pageIndex ?: evidence.resolvedPageIndex
        val notice = if (spans.getOrNull(startIndex)?.rects.isNullOrEmpty()) {
            "Jumped to Page ${targetPage + 1} (exact text box unavailable for this excerpt)"
        } else {
            null
        }

        _uiState.update {
            it.copy(
                activeFocusSpans = spans,
                activeFocusIndex = startIndex,
                focusContextLabel = contextLabel,
                currentPageIndex = targetPage.coerceIn(0, (it.pageCount - 1).coerceAtLeast(0)),
                currentTab = ReaderTab.READ,
                snackMessage = notice
            )
        }
    }

    fun generateAnalysis() {
        val currentDoc = _uiState.value.document ?: return
        val index = indexedPaper ?: return
        if (_uiState.value.isAnalyzing) return

        viewModelScope.launch {
            val currentSettings = settingsRepository.getSettings()
            if (!currentSettings.isAiReady(aiService.isFirebaseConfigured)) {
                _uiState.update {
                    it.copy(
                        analysisError = "Configure Firebase AI Logic (google-services.json) or add a Gemini API key in Settings."
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(isAnalyzing = true, analysisError = null) }
            try {
                val analysis = aiService.analyzePaper(index, currentSettings)
                val updatedDoc = paperStore.updateAnalysis(currentDoc.id, analysis)
                    ?: currentDoc.copy(analysis = analysis)
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        document = updatedDoc,
                        allHighlights = buildAllHighlights(updatedDoc),
                        snackMessage = "Summary, Method & Results ready with highlighted sources"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        analysisError = e.message ?: "Failed to analyze research paper."
                    )
                }
            }
        }
    }

    fun updateQuestionDraft(text: String) {
        _uiState.update { it.copy(questionDraft = text) }
    }

    fun askQuestion(customPrompt: String? = null) {
        val state = _uiState.value
        val question = (customPrompt ?: state.questionDraft).trim()
        val currentDoc = state.document ?: return
        val index = indexedPaper ?: return
        if (question.isEmpty() || state.isAsking) return

        viewModelScope.launch {
            val currentSettings = settingsRepository.getSettings()
            val userMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = true,
                text = question,
                createdAtMillis = System.currentTimeMillis()
            )
            val messagesWithQuestion = currentDoc.messages + userMsg
            val updatedDocPending = currentDoc.copy(messages = messagesWithQuestion)
            _uiState.update {
                it.copy(
                    document = updatedDocPending,
                    questionDraft = if (customPrompt == null) "" else it.questionDraft,
                    isAsking = true
                )
            }
            paperStore.updateMessages(currentDoc.id, messagesWithQuestion)

            try {
                val answerMsg = aiService.askPaper(
                    paper = index,
                    question = question,
                    recentHistory = currentDoc.messages,
                    settings = currentSettings
                )
                val finalMessages = messagesWithQuestion + answerMsg
                val updatedDoc = paperStore.updateMessages(currentDoc.id, finalMessages)
                    ?: currentDoc.copy(messages = finalMessages)
                _uiState.update {
                    it.copy(
                        document = updatedDoc,
                        allHighlights = buildAllHighlights(updatedDoc),
                        isAsking = false
                    )
                }
            } catch (e: Exception) {
                val errMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = e.message ?: "Could not get an answer from Gemini.",
                    createdAtMillis = System.currentTimeMillis(),
                    isError = true
                )
                val finalMessages = messagesWithQuestion + errMsg
                val updatedDoc = paperStore.updateMessages(currentDoc.id, finalMessages)
                    ?: currentDoc.copy(messages = finalMessages)
                _uiState.update {
                    it.copy(
                        document = updatedDoc,
                        isAsking = false
                    )
                }
            }
        }
    }

    fun clearChat() {
        val currentDoc = _uiState.value.document ?: return
        viewModelScope.launch {
            val updated = paperStore.updateMessages(currentDoc.id, emptyList())
                ?: currentDoc.copy(messages = emptyList())
            _uiState.update {
                it.copy(
                    document = updated,
                    allHighlights = buildAllHighlights(updated),
                    activeFocusSpans = it.activeFocusSpans.filter { span -> span.category != HighlightCategory.QA },
                    activeFocusIndex = 0
                )
            }
        }
    }

    fun buildShareableBrief(analysis: PaperAnalysis): String = buildString {
        if (analysis.title.isNotBlank()) appendLine(analysis.title)
        if (analysis.authors.isNotBlank()) appendLine(analysis.authors)
        if (analysis.yearOrVenue.isNotBlank()) appendLine(analysis.yearOrVenue)
        appendLine()
        if (analysis.oneLineTakeaway.isNotBlank()) {
            appendLine("Takeaway: ${analysis.oneLineTakeaway}")
            appendLine()
        }
        appendLine("SUMMARY")
        appendLine(analysis.summary.overview)
        analysis.summary.keyPoints.forEach { appendLine("- $it") }
        appendLine()
        appendLine("METHOD")
        appendLine(analysis.method.overview)
        analysis.method.keyPoints.forEach { appendLine("- $it") }
        appendLine()
        appendLine("RESULTS")
        appendLine(analysis.results.overview)
        analysis.results.keyPoints.forEach { appendLine("- $it") }
        if (analysis.metrics.isNotEmpty()) {
            appendLine()
            appendLine("KEY METRICS")
            analysis.metrics.forEach { appendLine("- ${it.label}: ${it.value} ${it.context}".trim()) }
        }
        if (analysis.limitations.isNotEmpty()) {
            appendLine()
            appendLine("LIMITATIONS")
            analysis.limitations.forEach { appendLine("- $it") }
        }
    }.trim()

    fun dismissSnack() {
        _uiState.update { it.copy(snackMessage = null) }
    }

    fun dismissAnalysisError() {
        _uiState.update { it.copy(analysisError = null) }
    }

    private fun buildAllHighlights(doc: PaperDocument): List<HighlightSpan> {
        val result = ArrayList<HighlightSpan>()
        val analysis = doc.analysis
        if (analysis != null) {
            fun addSection(items: List<SourceEvidence>, category: HighlightCategory) {
                items.forEach { ev ->
                    if (ev.rects.isNotEmpty()) {
                        result.add(
                            HighlightSpan(
                                id = ev.id,
                                pageIndex = ev.resolvedPageIndex,
                                quote = ev.quote,
                                section = ev.section,
                                label = category.displayName,
                                whyRelevant = ev.whyRelevant,
                                category = category,
                                rects = ev.rects,
                                matchScore = ev.matchScore
                            )
                        )
                    }
                }
            }
            addSection(analysis.summary.evidence, HighlightCategory.SUMMARY)
            addSection(analysis.method.evidence, HighlightCategory.METHOD)
            addSection(analysis.results.evidence, HighlightCategory.RESULTS)
        }
        doc.messages.forEach { msg ->
            msg.citations.forEach { ev ->
                if (ev.rects.isNotEmpty()) {
                    result.add(
                        HighlightSpan(
                            id = ev.id,
                            pageIndex = ev.resolvedPageIndex,
                            quote = ev.quote,
                            section = ev.section,
                            label = HighlightCategory.QA.displayName,
                            whyRelevant = ev.whyRelevant,
                            category = HighlightCategory.QA,
                            rects = ev.rects,
                            matchScore = ev.matchScore
                        )
                    )
                }
            }
        }
        return result
    }

    override fun onCleared() {
        super.onCleared()
        pageRenderer?.close()
        pageRenderer = null
    }

    class Factory(
        private val paperId: String,
        private val paperStore: PaperStore,
        private val aiService: PaperAiService,
        private val settingsRepository: SettingsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ReaderViewModel(paperId, paperStore, aiService, settingsRepository) as T
        }
    }
}
