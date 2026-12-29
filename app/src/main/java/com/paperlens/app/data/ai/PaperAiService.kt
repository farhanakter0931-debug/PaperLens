package com.paperlens.app.data.ai

import com.paperlens.app.data.model.AiProvider
import com.paperlens.app.data.model.AppSettings
import com.paperlens.app.data.model.ChatMessage
import com.paperlens.app.data.model.IndexedPaper
import com.paperlens.app.data.model.MetricHighlight
import com.paperlens.app.data.model.PaperAnalysis
import com.paperlens.app.data.model.SectionBrief
import com.paperlens.app.data.model.SourceEvidence
import com.paperlens.app.data.pdf.HighlightMatcher
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Unified AI facade routing requests through **Firebase AI Logic** (default when
 * `google-services.json` is configured) or the **Direct Gemini API Key** client.
 */
class PaperAiService(
    private val firebaseAiClient: FirebaseAiClient,
    private val geminiApiClient: GeminiApiClient
) {
    val isFirebaseConfigured: Boolean
        get() = firebaseAiClient.isFirebaseAvailable()

    suspend fun testConnection(settings: AppSettings): Result<Long> {
        return when (settings.aiProvider) {
            AiProvider.FIREBASE -> firebaseAiClient.testConnection(settings.modelName)
            AiProvider.DIRECT_API -> geminiApiClient.testConnection(settings.apiKey, settings.modelName)
        }
    }

    suspend fun analyzePaper(paper: IndexedPaper, settings: AppSettings): PaperAnalysis {
        return when (settings.aiProvider) {
            AiProvider.FIREBASE -> firebaseAiClient.analyzePaper(paper, settings.modelName)
            AiProvider.DIRECT_API -> geminiApiClient.analyzePaper(paper, settings)
        }
    }

    suspend fun askPaper(
        paper: IndexedPaper,
        question: String,
        recentHistory: List<ChatMessage>,
        settings: AppSettings
    ): ChatMessage {
        return when (settings.aiProvider) {
            AiProvider.FIREBASE -> firebaseAiClient.askPaper(paper, question, recentHistory, settings.modelName)
            AiProvider.DIRECT_API -> geminiApiClient.askPaper(paper, question, recentHistory, settings)
        }
    }
}

object AiPromptBuilder {
    fun buildAnalysisPrompt(paper: IndexedPaper): String {
        val docText = paper.buildPromptDocument(maxChars = 170_000)
        return """
            You are an expert research paper analyst. Read the entire research paper below (each page is marked with `=== PAGE N ===`) and produce a structured breakdown covering:
            1. Summary (problem, motivation, high-level approach, core contributions)
            2. Method (architecture/algorithm/experimental design, datasets/materials, procedure, evaluation setup)
            3. Results (main empirical or theoretical findings, comparisons against baselines, key numbers)
            4. Key quantitative metrics (up to 6 crisp metric cards)
            5. Limitations noted by the authors or clearly apparent from the paper.

            CRITICAL RULES FOR EVIDENCE QUOTES:
            - For each section (summary, method, results), include 2 to 4 `evidence` entries pointing to the EXACT passages in the paper supporting that section.
            - Each `quote` MUST be copied VERBATIM (exact words, no paraphrasing) from the paper text, ideally 12 to 32 words long so it can be highlighted accurately on the PDF page.
            - Each `page` MUST be the exact 1-based integer page number from the `=== PAGE N ===` marker where that quote appears.
            - Do NOT invent numbers, authors, venues, or findings not present in the paper.

            RESEARCH PAPER TEXT:
            $docText
        """.trimIndent()
    }

    fun qaSystemInstruction(): String = """
        You are PaperLens, an accurate research paper reading assistant.
        Answer the user's question STRICTLY based on the provided research paper text.
        - If the paper does not contain the answer, set `confidence` to "not_found" and explain clearly that the paper does not specify it.
        - Provide 1 to 4 `citations` with EXACT VERBATIM quotes copied word-for-word from the paper text (10 to 32 words each) showing exactly where your answer comes from.
        - Always give the exact 1-based `page` number from `=== PAGE N ===`.
        - Be clear, concise, and scholarly. Do not hallucinate outside facts.
    """.trimIndent()

    fun buildQaUserPrompt(
        paper: IndexedPaper,
        question: String,
        recentHistory: List<ChatMessage>
    ): String {
        val docText = paper.buildPromptDocument(maxChars = 160_000)
        val historyText = recentHistory
            .filter { !it.isError }
            .takeLast(6)
            .joinToString("\n") { msg ->
                val role = if (msg.isUser) "User" else "Assistant"
                "$role: ${msg.text.take(500)}"
            }

        return buildString {
            append("RESEARCH PAPER TEXT:\n")
            append(docText)
            if (historyText.isNotBlank()) {
                append("\n\nRECENT CONVERSATION:\n")
                append(historyText)
            }
            append("\n\nUSER QUESTION:\n")
            append(question.trim())
        }
    }
}

object AiResponseParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("```")) {
            trimmed
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
        } else {
            trimmed
        }
    }

    fun parseAnalysis(rawText: String, paper: IndexedPaper, modelUsed: String): PaperAnalysis {
        val parsed = json.decodeFromString<RawAnalysisResponse>(stripCodeFences(rawText))
        return PaperAnalysis(
            title = parsed.title.trim(),
            authors = parsed.authors.trim(),
            yearOrVenue = parsed.yearOrVenue.trim(),
            oneLineTakeaway = parsed.oneLineTakeaway.trim(),
            summary = SectionBrief(
                overview = parsed.summary.overview.trim(),
                keyPoints = parsed.summary.keyPoints.map { it.trim() }.filter { it.isNotEmpty() },
                evidence = resolveEvidenceList(parsed.summary.evidence, paper)
            ),
            method = SectionBrief(
                overview = parsed.method.overview.trim(),
                keyPoints = parsed.method.keyPoints.map { it.trim() }.filter { it.isNotEmpty() },
                evidence = resolveEvidenceList(parsed.method.evidence, paper)
            ),
            results = SectionBrief(
                overview = parsed.results.overview.trim(),
                keyPoints = parsed.results.keyPoints.map { it.trim() }.filter { it.isNotEmpty() },
                evidence = resolveEvidenceList(parsed.results.evidence, paper)
            ),
            metrics = parsed.metrics.map {
                MetricHighlight(
                    label = it.label.trim(),
                    value = it.value.trim(),
                    context = it.context.trim()
                )
            }.filter { it.label.isNotEmpty() && it.value.isNotEmpty() },
            limitations = parsed.limitations.map { it.trim() }.filter { it.isNotEmpty() },
            modelUsed = modelUsed,
            generatedAtMillis = System.currentTimeMillis()
        )
    }

    fun parseQa(rawText: String, paper: IndexedPaper): ChatMessage {
        val parsed = json.decodeFromString<RawQaResponse>(stripCodeFences(rawText))
        return ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = false,
            text = parsed.answer.trim(),
            confidence = parsed.confidence.trim().lowercase(),
            citations = resolveEvidenceList(parsed.citations, paper),
            createdAtMillis = System.currentTimeMillis()
        )
    }

    private fun resolveEvidenceList(
        rawList: List<RawEvidence>,
        paper: IndexedPaper
    ): List<SourceEvidence> {
        return rawList
            .filter { it.quote.isNotBlank() }
            .map { ev ->
                val match = HighlightMatcher.findQuote(paper, ev.quote, ev.page)
                val safeHint = (ev.page - 1).coerceIn(0, (paper.pages.size - 1).coerceAtLeast(0))
                SourceEvidence(
                    id = UUID.randomUUID().toString(),
                    page = if (match != null) match.pageIndex + 1 else safeHint + 1,
                    resolvedPageIndex = match?.pageIndex ?: safeHint,
                    quote = ev.quote.trim(),
                    section = ev.section.trim(),
                    whyRelevant = ev.whyRelevant.trim(),
                    rects = match?.rects.orEmpty(),
                    matchScore = match?.score ?: 0f
                )
            }
    }

    @Serializable
    private data class RawEvidence(
        val page: Int = 1,
        val quote: String = "",
        val section: String = "",
        val whyRelevant: String = ""
    )

    @Serializable
    private data class RawSection(
        val overview: String = "",
        val keyPoints: List<String> = emptyList(),
        val evidence: List<RawEvidence> = emptyList()
    )

    @Serializable
    private data class RawMetric(
        val label: String = "",
        val value: String = "",
        val context: String = ""
    )

    @Serializable
    private data class RawAnalysisResponse(
        val title: String = "",
        val authors: String = "",
        val yearOrVenue: String = "",
        val oneLineTakeaway: String = "",
        val summary: RawSection = RawSection(),
        val method: RawSection = RawSection(),
        val results: RawSection = RawSection(),
        val metrics: List<RawMetric> = emptyList(),
        val limitations: List<String> = emptyList()
    )

    @Serializable
    private data class RawQaResponse(
        val answer: String = "",
        val confidence: String = "medium",
        val citations: List<RawEvidence> = emptyList()
    )
}
