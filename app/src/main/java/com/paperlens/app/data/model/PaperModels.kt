package com.paperlens.app.data.model

import kotlinx.serialization.Serializable

@Serializable
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerY: Float get() = (top + bottom) / 2f
}

@Serializable
enum class HighlightCategory(val displayName: String) {
    SUMMARY("Summary"),
    METHOD("Method"),
    RESULTS("Results"),
    QA("Answer Source")
}

@Serializable
data class HighlightSpan(
    val id: String,
    val pageIndex: Int,
    val quote: String,
    val section: String = "",
    val label: String = "",
    val whyRelevant: String = "",
    val category: HighlightCategory,
    val rects: List<NormalizedRect> = emptyList(),
    val matchScore: Float = 0f
)

@Serializable
data class SourceEvidence(
    val id: String,
    val page: Int, // 1-based page number from AI
    val resolvedPageIndex: Int, // 0-based page index matched in PDF
    val quote: String,
    val section: String = "",
    val whyRelevant: String = "",
    val rects: List<NormalizedRect> = emptyList(),
    val matchScore: Float = 0f
)

@Serializable
data class SectionBrief(
    val overview: String = "",
    val keyPoints: List<String> = emptyList(),
    val evidence: List<SourceEvidence> = emptyList()
)

@Serializable
data class MetricHighlight(
    val label: String = "",
    val value: String = "",
    val context: String = ""
)

@Serializable
data class PaperAnalysis(
    val title: String = "",
    val authors: String = "",
    val yearOrVenue: String = "",
    val oneLineTakeaway: String = "",
    val summary: SectionBrief = SectionBrief(),
    val method: SectionBrief = SectionBrief(),
    val results: SectionBrief = SectionBrief(),
    val metrics: List<MetricHighlight> = emptyList(),
    val limitations: List<String> = emptyList(),
    val modelUsed: String = "",
    val generatedAtMillis: Long = 0L
)

@Serializable
data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val confidence: String = "",
    val citations: List<SourceEvidence> = emptyList(),
    val createdAtMillis: Long = 0L,
    val isError: Boolean = false
)

@Serializable
data class PaperDocument(
    val id: String,
    val fileName: String,
    val title: String,
    val pageCount: Int,
    val wordCount: Int,
    val fileSizeBytes: Long,
    val addedAtMillis: Long,
    val lastOpenedAtMillis: Long,
    val analysis: PaperAnalysis? = null,
    val messages: List<ChatMessage> = emptyList()
)

@Serializable
data class IndexedWord(
    val raw: String,
    val normalized: String,
    val rect: NormalizedRect
)

@Serializable
data class IndexedPage(
    val pageIndex: Int, // 0-based
    val text: String,
    val words: List<IndexedWord>
)

@Serializable
data class IndexedPaper(
    val paperId: String,
    val pages: List<IndexedPage>
) {
    val totalWords: Int
        get() = pages.sumOf { it.words.size }

    fun buildPromptDocument(maxChars: Int = 180_000): String {
        val sb = StringBuilder()
        for (page in pages) {
            val header = "\n\n=== PAGE ${page.pageIndex + 1} ===\n"
            if (sb.length + header.length >= maxChars) break
            sb.append(header)
            val remaining = maxChars - sb.length
            val pageText = page.text.trim()
            if (pageText.length <= remaining) {
                sb.append(pageText)
            } else {
                sb.append(pageText.substring(0, remaining))
                sb.append("\n[...truncated due to length limit...]")
                break
            }
        }
        return sb.toString()
    }
}

@Serializable
enum class AiProvider(val displayName: String) {
    FIREBASE("Firebase AI Logic"),
    DIRECT_API("Direct Gemini API Key")
}

@Serializable
data class AppSettings(
    val aiProvider: AiProvider = AiProvider.FIREBASE,
    val apiKey: String = "",
    val modelName: String = DEFAULT_MODEL_NAME,
    val keepHighlightsVisible: Boolean = true,
    val highlightOpacity: Float = 0.36f
) {
    fun isAiReady(firebaseConfigured: Boolean): Boolean = when (aiProvider) {
        AiProvider.FIREBASE -> firebaseConfigured
        AiProvider.DIRECT_API -> apiKey.isNotBlank()
    }

    companion object {
        const val DEFAULT_MODEL_NAME = "gemini-helium"
        val SUGGESTED_MODELS = listOf(
            "gemini-helium",
            "gemini-4-neon",
            "gemini-4-carbon",
            "gemini-3.5-flash-lite"
        )
    }
}
