package com.example.domain

import com.example.data.local.AuditSanitizer
import com.example.data.model.AiProvider
import com.example.data.security.KeystoreVault
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class AiCompletionResult(
    val isSuccess: Boolean,
    val text: String = "",
    val providerUsed: AiProvider,
    val modelUsed: String,
    val tokenCount: Int = 0,
    val latencyMs: Long = 0L,
    val usedFallback: Boolean = false,
    val errorMessage: String = ""
)

/**
 * Multi-provider BYOK REST gateway supporting:
 * - Google Gemini REST API (generateContent)
 * - OpenAI-compatible REST endpoints (/chat/completions)
 * - Anthropic Claude REST API (/v1/messages)
 */
class AiGateway(private val vault: KeystoreVault) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )

    suspend fun complete(
        systemPrompt: String,
        userPrompt: String,
        preferredProvider: AiProvider? = null,
        imageBase64: String? = null
    ): AiCompletionResult = withContext(Dispatchers.IO) {
        val primary = preferredProvider ?: vault.getActiveProvider()
        val fallback = vault.getFallbackProvider()?.takeIf { it != primary }

        val firstAttempt = invokeProvider(primary, systemPrompt, userPrompt, imageBase64)
        if (firstAttempt.isSuccess || fallback == null) return@withContext firstAttempt

        // Fallback only if secondary provider has a configured key
        if (!vault.getProviderConfig(fallback).hasKey) return@withContext firstAttempt

        val fallbackAttempt = invokeProvider(fallback, systemPrompt, userPrompt, imageBase64)
        if (fallbackAttempt.isSuccess) {
            fallbackAttempt.copy(usedFallback = true)
        } else {
            AiCompletionResult(
                isSuccess = false,
                providerUsed = primary,
                modelUsed = firstAttempt.modelUsed,
                latencyMs = firstAttempt.latencyMs + fallbackAttempt.latencyMs,
                errorMessage = "Primary (${primary.displayName}): ${firstAttempt.errorMessage} | Fallback (${fallback.displayName}): ${fallbackAttempt.errorMessage}"
            )
        }
    }

    suspend fun testConnection(provider: AiProvider): AiCompletionResult =
        complete(
            systemPrompt = "Respond with one word: OK",
            userPrompt = "Ping",
            preferredProvider = provider
        )

    private fun invokeProvider(
        provider: AiProvider,
        systemPrompt: String,
        userPrompt: String,
        imageBase64: String? = null
    ): AiCompletionResult {
        val cfg = vault.getProviderConfig(provider)
        val apiKey = vault.getApiKey(provider)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return AiCompletionResult(
                isSuccess = false,
                providerUsed = provider,
                modelUsed = cfg.model,
                errorMessage = "No API key saved for ${provider.displayName}. Add one in Settings."
            )
        }

        val cleanBase = cfg.baseUrl.trimEnd('/')
        if (OriginValidator.extractHttpsHost(cleanBase) == null) {
            return AiCompletionResult(
                isSuccess = false,
                providerUsed = provider,
                modelUsed = cfg.model,
                errorMessage = "Provider base URL must be a valid public HTTPS origin."
            )
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(cfg.timeoutSec.toLong(), TimeUnit.SECONDS)
            .readTimeout(cfg.timeoutSec.toLong(), TimeUnit.SECONDS)
            .writeTimeout(cfg.timeoutSec.toLong(), TimeUnit.SECONDS)
            .build()

        val startMs = System.currentTimeMillis()
        return try {
            val request = when (provider) {
                AiProvider.GEMINI -> buildGeminiRequest(cleanBase, cfg.model, apiKey, systemPrompt, userPrompt, cfg.maxTokens, imageBase64)
                AiProvider.OPENAI_COMPATIBLE -> buildOpenAiRequest(cleanBase, cfg.model, apiKey, systemPrompt, userPrompt, cfg.maxTokens, imageBase64)
                AiProvider.ANTHROPIC -> buildAnthropicRequest(cleanBase, cfg.model, apiKey, systemPrompt, userPrompt, cfg.maxTokens, imageBase64)
            }
            client.newCall(request).execute().use { response ->
                val latency = System.currentTimeMillis() - startMs
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val hint = when (response.code) {
                        401, 403 -> "Authentication rejected (HTTP ${response.code}). Verify your API key."
                        404 -> "Model or endpoint not found (HTTP 404). Check model name and base URL."
                        429 -> "Rate limit or quota reached (HTTP 429). Retry shortly."
                        else -> "Provider returned HTTP ${response.code}."
                    }
                    return AiCompletionResult(
                        isSuccess = false,
                        providerUsed = provider,
                        modelUsed = cfg.model,
                        latencyMs = latency,
                        errorMessage = AuditSanitizer.sanitize(hint)
                    )
                }
                val parsed = parseResponse(provider, rawBody)
                AiCompletionResult(
                    isSuccess = parsed.first.isNotBlank(),
                    text = parsed.first.trim(),
                    providerUsed = provider,
                    modelUsed = cfg.model,
                    tokenCount = parsed.second,
                    latencyMs = latency,
                    errorMessage = if (parsed.first.isBlank()) "Empty response returned by provider." else ""
                )
            }
        } catch (ex: Exception) {
            AiCompletionResult(
                isSuccess = false,
                providerUsed = provider,
                modelUsed = cfg.model,
                latencyMs = System.currentTimeMillis() - startMs,
                errorMessage = AuditSanitizer.sanitize(ex.message ?: "Network error contacting provider.")
            )
        }
    }

    private fun buildGeminiRequest(
        baseUrl: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        imageBase64: String?
    ): Request {
        val url = "$baseUrl/v1beta/models/${model.trim()}:generateContent"
        val userParts = buildList<Map<String, Any>> {
            add(mapOf("text" to userPrompt))
            if (!imageBase64.isNullOrBlank()) {
                add(
                    mapOf(
                        "inline_data" to mapOf(
                            "mime_type" to "image/jpeg",
                            "data" to imageBase64
                        )
                    )
                )
            }
        }
        val payload = mapOf(
            "system_instruction" to mapOf("parts" to listOf(mapOf("text" to systemPrompt))),
            "contents" to listOf(mapOf("role" to "user", "parts" to userParts)),
            "generationConfig" to mapOf("maxOutputTokens" to maxTokens, "temperature" to 0.4)
        )
        return Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .post(mapAdapter.toJson(payload).toRequestBody(jsonMedia))
            .build()
    }

    private fun buildOpenAiRequest(
        baseUrl: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        imageBase64: String?
    ): Request {
        val url = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        val userContent: Any = if (!imageBase64.isNullOrBlank()) {
            listOf(
                mapOf("type" to "text", "text" to userPrompt),
                mapOf(
                    "type" to "image_url",
                    "image_url" to mapOf(
                        "url" to "data:image/jpeg;base64,$imageBase64",
                        "detail" to "low"
                    )
                )
            )
        } else {
            userPrompt
        }
        val payload = mapOf(
            "model" to model.trim(),
            "max_tokens" to maxTokens,
            "temperature" to 0.4,
            "messages" to listOf(
                mapOf("role" to "system", "content" to systemPrompt),
                mapOf("role" to "user", "content" to userContent)
            )
        )
        return Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .post(mapAdapter.toJson(payload).toRequestBody(jsonMedia))
            .build()
    }

    private fun buildAnthropicRequest(
        baseUrl: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        imageBase64: String?
    ): Request {
        val url = if (baseUrl.endsWith("/v1/messages")) baseUrl else "$baseUrl/v1/messages"
        val userContent: Any = if (!imageBase64.isNullOrBlank()) {
            listOf(
                mapOf(
                    "type" to "image",
                    "source" to mapOf(
                        "type" to "base64",
                        "media_type" to "image/jpeg",
                        "data" to imageBase64
                    )
                ),
                mapOf("type" to "text", "text" to userPrompt)
            )
        } else {
            userPrompt
        }
        val payload = mapOf(
            "model" to model.trim(),
            "max_tokens" to maxTokens,
            "system" to systemPrompt,
            "messages" to listOf(mapOf("role" to "user", "content" to userContent))
        )
        return Request.Builder()
            .url(url)
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .post(mapAdapter.toJson(payload).toRequestBody(jsonMedia))
            .build()
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseResponse(provider: AiProvider, rawBody: String): Pair<String, Int> {
        val root = runCatching { mapAdapter.fromJson(rawBody) }.getOrNull() ?: return "" to 0
        return when (provider) {
            AiProvider.GEMINI -> {
                val candidates = root["candidates"] as? List<Map<String, Any?>>
                val content = candidates?.firstOrNull()?.get("content") as? Map<String, Any?>
                val parts = content?.get("parts") as? List<Map<String, Any?>>
                val text = parts?.mapNotNull { it["text"] as? String }?.joinToString("\n").orEmpty()
                val usage = root["usageMetadata"] as? Map<String, Any?>
                val tokens = (usage?.get("totalTokenCount") as? Number)?.toInt() ?: 0
                text to tokens
            }
            AiProvider.OPENAI_COMPATIBLE -> {
                val choices = root["choices"] as? List<Map<String, Any?>>
                val message = choices?.firstOrNull()?.get("message") as? Map<String, Any?>
                val text = (message?.get("content") as? String).orEmpty()
                val usage = root["usage"] as? Map<String, Any?>
                val tokens = (usage?.get("total_tokens") as? Number)?.toInt() ?: 0
                text to tokens
            }
            AiProvider.ANTHROPIC -> {
                val content = root["content"] as? List<Map<String, Any?>>
                val text = content?.firstOrNull { it["type"] == "text" }?.get("text") as? String ?: ""
                val usage = root["usage"] as? Map<String, Any?>
                val inTok = (usage?.get("input_tokens") as? Number)?.toInt() ?: 0
                val outTok = (usage?.get("output_tokens") as? Number)?.toInt() ?: 0
                text to (inTok + outTok)
            }
        }
    }
}
