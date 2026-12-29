package com.paperlens.app.data.ai

import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.paperlens.app.data.model.AppSettings
import com.paperlens.app.data.model.ChatMessage
import com.paperlens.app.data.model.IndexedPaper
import com.paperlens.app.data.model.PaperAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Calls Gemini through **Firebase AI Logic** (Gemini Developer API backend),
 * so users never have to type or bundle a raw API key inside the APK.
 */
class FirebaseAiClient {

    fun isFirebaseAvailable(): Boolean {
        return try {
            FirebaseApp.getInstance()
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun testConnection(modelName: String): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInitialized()
            val modelId = modelName.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME }
            val start = System.currentTimeMillis()
            val model = Firebase.ai(backend = GenerativeBackend.googleAI())
                .generativeModel(
                    modelName = modelId,
                    generationConfig = generationConfig {
                        temperature = 0.0f
                        maxOutputTokens = 16
                    }
                )
            val response = model.generateContent("Reply with exactly: OK")
            if (response.text.isNullOrBlank()) {
                throw GeminiApiException("Firebase AI Logic returned an empty response.")
            }
            System.currentTimeMillis() - start
        }
    }

    suspend fun analyzePaper(
        paper: IndexedPaper,
        modelName: String
    ): PaperAnalysis = withContext(Dispatchers.IO) {
        ensureInitialized()
        if (paper.totalWords < 30) {
            throw GeminiApiException(
                "This PDF has very little selectable text (it may be scanned or image-only). " +
                    "Please upload a text-based research paper PDF."
            )
        }

        val modelId = modelName.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME }
        val prompt = AiPromptBuilder.buildAnalysisPrompt(paper)

        val model = Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(
                modelName = modelId,
                generationConfig = generationConfig {
                    temperature = 0.2f
                    responseMimeType = "application/json"
                    responseSchema = analysisSchema()
                }
            )

        val response = try {
            model.generateContent(prompt)
        } catch (e: Exception) {
            throw GeminiApiException(friendlyFirebaseError(e, modelId))
        }

        val rawText = response.text
        if (rawText.isNullOrBlank()) {
            throw GeminiApiException("Firebase AI Logic returned no content for this paper.")
        }

        AiResponseParser.parseAnalysis(rawText, paper, modelId)
    }

    suspend fun askPaper(
        paper: IndexedPaper,
        question: String,
        recentHistory: List<ChatMessage>,
        modelName: String
    ): ChatMessage = withContext(Dispatchers.IO) {
        ensureInitialized()
        if (paper.totalWords < 30) {
            throw GeminiApiException("This PDF has no selectable text layer to search or highlight.")
        }

        val modelId = modelName.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME }
        val systemText = AiPromptBuilder.qaSystemInstruction()
        val userPrompt = AiPromptBuilder.buildQaUserPrompt(paper, question, recentHistory)

        val model = Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(
                modelName = modelId,
                systemInstruction = content { text(systemText) },
                generationConfig = generationConfig {
                    temperature = 0.15f
                    responseMimeType = "application/json"
                    responseSchema = qaSchema()
                }
            )

        val response = try {
            model.generateContent(userPrompt)
        } catch (e: Exception) {
            throw GeminiApiException(friendlyFirebaseError(e, modelId))
        }

        val rawText = response.text
        if (rawText.isNullOrBlank()) {
            throw GeminiApiException("Firebase AI Logic returned an empty answer.")
        }

        AiResponseParser.parseQa(rawText, paper)
    }

    private fun ensureInitialized() {
        if (!isFirebaseAvailable()) {
            throw GeminiApiException(
                "Firebase is not configured in this build yet. Add app/google-services.json " +
                    "(or set GitHub Secret GOOGLE_SERVICES_JSON and rebuild), or switch to Direct Gemini API Key in Settings."
            )
        }
    }

    private fun friendlyFirebaseError(e: Exception, modelId: String): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("PERMISSION_DENIED", ignoreCase = true) ->
                "Firebase AI Logic is not enabled for this project yet. Run `npx -y firebase-tools@latest init ailogic` or enable it in Firebase Console."
            msg.contains("App Check", ignoreCase = true) ->
                "Firebase App Check rejected this build. For debug APKs, copy the debug token from Logcat into Firebase Console -> App Check -> Manage debug tokens."
            msg.contains("NOT_FOUND", ignoreCase = true) ->
                "Model '$modelId' was not found. Pick another model in Settings."
            msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) || msg.contains("quota", ignoreCase = true) ->
                "Quota or rate limit reached for '$modelId'. Try again shortly or switch models."
            msg.isNotBlank() -> msg
            else -> "Firebase AI Logic request failed."
        }
    }

    private fun evidenceItemSchema(): Schema = Schema.obj(
        properties = mapOf(
            "page" to Schema.integer("1-based page number from === PAGE N ==="),
            "quote" to Schema.string("Exact verbatim excerpt copied word-for-word from the paper"),
            "section" to Schema.string("Section name where the quote appears"),
            "whyRelevant" to Schema.string("Short reason this excerpt supports the claim")
        )
    )

    private fun sectionSchema(): Schema = Schema.obj(
        properties = mapOf(
            "overview" to Schema.string("Clear concise overview paragraph"),
            "keyPoints" to Schema.array(Schema.string("Key bullet point")),
            "evidence" to Schema.array(evidenceItemSchema())
        )
    )

    private fun analysisSchema(): Schema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string("Paper title"),
            "authors" to Schema.string("Authors if shown"),
            "yearOrVenue" to Schema.string("Publication year or venue if shown"),
            "oneLineTakeaway" to Schema.string("Single-sentence core takeaway"),
            "summary" to sectionSchema(),
            "method" to sectionSchema(),
            "results" to sectionSchema(),
            "metrics" to Schema.array(
                Schema.obj(
                    properties = mapOf(
                        "label" to Schema.string("Metric name"),
                        "value" to Schema.string("Metric value"),
                        "context" to Schema.string("Dataset or comparison context")
                    ),
                    optionalProperties = listOf("context")
                )
            ),
            "limitations" to Schema.array(Schema.string("Limitation noted by the authors"))
        ),
        optionalProperties = listOf("authors", "yearOrVenue")
    )

    private fun qaSchema(): Schema = Schema.obj(
        properties = mapOf(
            "answer" to Schema.string("Direct, grounded answer from the research paper"),
            "confidence" to Schema.enumeration(
                values = listOf("high", "medium", "low", "not_found"),
                description = "How strongly the paper supports this answer"
            ),
            "citations" to Schema.array(evidenceItemSchema())
        )
    )
}
