package com.paperlens.app.data.ai

import com.paperlens.app.data.model.AppSettings
import com.paperlens.app.data.model.ChatMessage
import com.paperlens.app.data.model.IndexedPaper
import com.paperlens.app.data.model.PaperAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class GeminiApiException(message: String, val statusCode: Int = 0) : Exception(message)

/**
 * Fallback direct Gemini REST API client (`v1beta/models/{model}:generateContent`)
 * used when the user chooses "Direct Gemini API Key" instead of Firebase AI Logic.
 */
class GeminiApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun testConnection(apiKey: String, modelName: String): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmedKey = apiKey.trim()
                if (trimmedKey.isEmpty()) {
                    throw GeminiApiException("Please enter your Gemini API key first.")
                }
                val start = System.currentTimeMillis()
                val body = buildJsonObject {
                    put("contents", buildJsonArray {
                        add(buildJsonObject {
                            put("parts", buildJsonArray {
                                add(buildJsonObject { put("text", "Reply with exactly: OK") })
                            })
                        })
                    })
                    put("generationConfig", buildJsonObject {
                        put("maxOutputTokens", 16)
                        put("temperature", 0.0)
                    })
                }
                callGenerateContent(trimmedKey, modelName.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME }, body)
                System.currentTimeMillis() - start
            }
        }

    suspend fun analyzePaper(
        paper: IndexedPaper,
        settings: AppSettings
    ): PaperAnalysis = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) {
            throw GeminiApiException("Gemini API key is missing. Add your key in Settings or switch to Firebase AI Logic.")
        }
        if (paper.totalWords < 30) {
            throw GeminiApiException(
                "This PDF has very little selectable text (it may be scanned or image-only). " +
                    "Please upload a text-based research paper PDF."
            )
        }

        val prompt = AiPromptBuilder.buildAnalysisPrompt(paper)
        val requestBody = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
                put("responseSchema", analysisSchema())
            })
        }

        val model = settings.modelName.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME }
        val rawText = callGenerateContent(settings.apiKey.trim(), model, requestBody)
        AiResponseParser.parseAnalysis(rawText, paper, model)
    }

    suspend fun askPaper(
        paper: IndexedPaper,
        question: String,
        recentHistory: List<ChatMessage>,
        settings: AppSettings
    ): ChatMessage = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) {
            throw GeminiApiException("Gemini API key is missing. Add your key in Settings or switch to Firebase AI Logic.")
        }
        if (paper.totalWords < 30) {
            throw GeminiApiException("This PDF has no selectable text layer to search or highlight.")
        }

        val systemInstruction = AiPromptBuilder.qaSystemInstruction()
        val userPrompt = AiPromptBuilder.buildQaUserPrompt(paper, question, recentHistory)

        val requestBody = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemInstruction) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.15)
                put("responseMimeType", "application/json")
                put("responseSchema", qaSchema())
            })
        }

        val model = settings.modelName.trim().ifEmpty { AppSettings.DEFAULT_MODEL_NAME }
        val rawText = callGenerateContent(settings.apiKey.trim(), model, requestBody)
        AiResponseParser.parseQa(rawText, paper)
    }

    private fun callGenerateContent(apiKey: String, model: String, payload: JsonObject): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .addHeader("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw GeminiApiException("Network error contacting Gemini API: ${e.message ?: "check your internet connection"}")
        }

        response.use { res ->
            val rawBody = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw GeminiApiException(parseApiError(res.code, rawBody, model), res.code)
            }

            val root = try {
                json.parseToJsonElement(rawBody).jsonObject
            } catch (_: Exception) {
                throw GeminiApiException("Unexpected response format from Gemini API.")
            }

            val candidates = root["candidates"]?.jsonArray
            if (candidates.isNullOrEmpty()) {
                val blockReason = root["promptFeedback"]
                    ?.jsonObject
                    ?.get("blockReason")
                    ?.jsonPrimitive
                    ?.contentOrNull
                throw GeminiApiException(
                    if (!blockReason.isNullOrBlank()) "Gemini blocked this request ($blockReason)."
                    else "Gemini returned an empty response."
                )
            }

            val parts = candidates[0]
                .jsonObject["content"]
                ?.jsonObject
                ?.get("parts")
                ?.jsonArray

            val combinedText = parts
                ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
                ?.joinToString("")
                .orEmpty()

            if (combinedText.isBlank()) {
                throw GeminiApiException("Gemini returned no text content.")
            }
            return combinedText
        }
    }

    private fun parseApiError(statusCode: Int, rawBody: String, model: String): String {
        val apiMessage = try {
            json.parseToJsonElement(rawBody)
                .jsonObject["error"]
                ?.jsonObject
                ?.get("message")
                ?.jsonPrimitive
                ?.contentOrNull
        } catch (_: Exception) {
            null
        }

        return when (statusCode) {
            400, 403 -> apiMessage ?: "Invalid or unauthorized Gemini API key. Check Settings."
            404 -> "Model '$model' was not found. Pick another model in Settings."
            429 -> "Rate limit or quota reached for '$model'. Wait a moment or switch models."
            else -> apiMessage ?: "Gemini API error (HTTP $statusCode)."
        }
    }

    private fun evidenceItemSchema(): JsonObject = buildJsonObject {
        put("type", "OBJECT")
        put("properties", buildJsonObject {
            put("page", buildJsonObject { put("type", "INTEGER") })
            put("quote", buildJsonObject { put("type", "STRING") })
            put("section", buildJsonObject { put("type", "STRING") })
            put("whyRelevant", buildJsonObject { put("type", "STRING") })
        })
        put("required", JsonArray(listOf(
            JsonPrimitive("page"),
            JsonPrimitive("quote"),
            JsonPrimitive("section"),
            JsonPrimitive("whyRelevant")
        )))
    }

    private fun sectionSchema(): JsonObject = buildJsonObject {
        put("type", "OBJECT")
        put("properties", buildJsonObject {
            put("overview", buildJsonObject { put("type", "STRING") })
            put("keyPoints", buildJsonObject {
                put("type", "ARRAY")
                put("items", buildJsonObject { put("type", "STRING") })
            })
            put("evidence", buildJsonObject {
                put("type", "ARRAY")
                put("items", evidenceItemSchema())
            })
        })
        put("required", JsonArray(listOf(
            JsonPrimitive("overview"),
            JsonPrimitive("keyPoints"),
            JsonPrimitive("evidence")
        )))
    }

    private fun analysisSchema(): JsonObject = buildJsonObject {
        put("type", "OBJECT")
        put("properties", buildJsonObject {
            put("title", buildJsonObject { put("type", "STRING") })
            put("authors", buildJsonObject { put("type", "STRING") })
            put("yearOrVenue", buildJsonObject { put("type", "STRING") })
            put("oneLineTakeaway", buildJsonObject { put("type", "STRING") })
            put("summary", sectionSchema())
            put("method", sectionSchema())
            put("results", sectionSchema())
            put("metrics", buildJsonObject {
                put("type", "ARRAY")
                put("items", buildJsonObject {
                    put("type", "OBJECT")
                    put("properties", buildJsonObject {
                        put("label", buildJsonObject { put("type", "STRING") })
                        put("value", buildJsonObject { put("type", "STRING") })
                        put("context", buildJsonObject { put("type", "STRING") })
                    })
                    put("required", JsonArray(listOf(
                        JsonPrimitive("label"),
                        JsonPrimitive("value")
                    )))
                })
            })
            put("limitations", buildJsonObject {
                put("type", "ARRAY")
                put("items", buildJsonObject { put("type", "STRING") })
            })
        })
        put("required", JsonArray(listOf(
            JsonPrimitive("title"),
            JsonPrimitive("oneLineTakeaway"),
            JsonPrimitive("summary"),
            JsonPrimitive("method"),
            JsonPrimitive("results"),
            JsonPrimitive("metrics"),
            JsonPrimitive("limitations")
        )))
    }

    private fun qaSchema(): JsonObject = buildJsonObject {
        put("type", "OBJECT")
        put("properties", buildJsonObject {
            put("answer", buildJsonObject { put("type", "STRING") })
            put("confidence", buildJsonObject {
                put("type", "STRING")
                put("enum", JsonArray(listOf(
                    JsonPrimitive("high"),
                    JsonPrimitive("medium"),
                    JsonPrimitive("low"),
                    JsonPrimitive("not_found")
                )))
            })
            put("citations", buildJsonObject {
                put("type", "ARRAY")
                put("items", evidenceItemSchema())
            })
        })
        put("required", JsonArray(listOf(
            JsonPrimitive("answer"),
            JsonPrimitive("confidence"),
            JsonPrimitive("citations")
        )))
    }
}
