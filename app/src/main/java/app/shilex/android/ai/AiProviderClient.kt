package app.shilex.android.ai

import app.shilex.android.Diag
import app.shilex.android.data.LiveModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class ProviderConnectionResult(
    val connected: Boolean,
    val provider: AiProvider,
    val message: String,
    val discoveredModels: List<AiModelInfo> = emptyList(),
    val latencyMs: Long = 0L,
)

sealed interface ProviderReply {
    data class Ok(val text: String) : ProviderReply
    data class Error(val code: String, val message: String) : ProviderReply
}

/**
 * Unified HTTP client implementing real API calls for all enabled providers:
 * - Google Gemini (`generativelanguage.googleapis.com`)
 * - OpenAI (`api.openai.com`)
 * - Anthropic Claude (`api.anthropic.com`)
 * - Compatible Custom OpenAI-style endpoints (e.g. OpenRouter, Groq, Together, local Ollama/vLLM)
 *
 * Security: Never logs API keys or full Authorization headers.
 */
class AiProviderClient(private val http: OkHttpClient) {

    suspend fun testConnection(
        provider: AiProvider,
        apiKey: String,
        customBaseUrl: String = AiProvider.CUSTOM.defaultBaseUrl,
        testModelId: String = "",
    ): ProviderConnectionResult = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        val formatCheck = KeyValidator.validateApiKey(provider, trimmedKey)
        if (!formatCheck.valid) {
            return@withContext ProviderConnectionResult(
                connected = false,
                provider = provider,
                message = formatCheck.message ?: "Invalid API key format.",
            )
        }
        val baseUrl = resolveBaseUrl(provider, customBaseUrl)
        if (provider == AiProvider.CUSTOM) {
            val urlCheck = KeyValidator.validateBaseUrl(baseUrl)
            if (!urlCheck.valid) {
                return@withContext ProviderConnectionResult(false, provider, urlCheck.message ?: "Invalid URL.")
            }
        }

        val started = System.currentTimeMillis()
        when (provider) {
            AiProvider.GEMINI -> when (val listed = LiveModels.refresh(http, trimmedKey)) {
                is LiveModels.Listed.Ok -> {
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    val models = (listed.visionModels + listed.models).distinct()
                        .map { AiModelCatalog.modelInfo(AiProvider.GEMINI, it, declaredMethods = if (it in listed.models) setOf("bidiGenerateContent") else emptySet()) }
                    ProviderConnectionResult(
                        connected = models.isNotEmpty(),
                        provider = provider,
                        message = if (models.isNotEmpty()) {
                            "Connected (${latency} ms) · ${listed.models.size} voice, ${listed.visionModels.size} vision models"
                        } else {
                            "Key verified, but no Gemini voice or vision models returned."
                        },
                        discoveredModels = models,
                        latencyMs = latency,
                    )
                }
                is LiveModels.Listed.Http -> ProviderConnectionResult(false, provider, httpFailureMessage(provider, listed.code))
                LiveModels.Listed.Offline -> ProviderConnectionResult(false, provider, "Network error reaching Google Gemini.")
            }

            AiProvider.OPENAI -> probeModelsEndpoint(
                provider = provider,
                url = "$baseUrl/models",
                headers = mapOf("Authorization" to "Bearer $trimmedKey"),
                startedAt = started,
            )

            AiProvider.CLAUDE -> {
                val res = probeModelsEndpoint(
                    provider = provider,
                    url = "$baseUrl/models",
                    headers = mapOf(
                        "x-api-key" to trimmedKey,
                        "anthropic-version" to ANTHROPIC_VERSION,
                    ),
                    startedAt = started,
                )
                if (res.connected || res.message.contains("rejected", ignoreCase = true)) {
                    res
                } else {
                    // Some Anthropic proxy gateways omit GET /v1/models; fall back to minimal messages check.
                    probeClaudeMessages(baseUrl, trimmedKey, testModelId.ifBlank { AiModelCatalog.defaultModelFor(AiProvider.CLAUDE) }, started)
                }
            }

            AiProvider.CUSTOM -> {
                val headers = buildMap<String, String> {
                    if (trimmedKey.isNotEmpty()) put("Authorization", "Bearer $trimmedKey")
                }
                val modelsProbe = probeModelsEndpoint(provider, "$baseUrl/models", headers, started)
                if (modelsProbe.connected) return@withContext modelsProbe
                if (modelsProbe.message.contains("rejected", ignoreCase = true)) return@withContext modelsProbe
                probeCustomChat(baseUrl, trimmedKey, testModelId.ifBlank { AiModelCatalog.defaultModelFor(AiProvider.CUSTOM) }, started)
            }
        }
    }

    suspend fun generate(
        provider: AiProvider,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imageJpegBase64: String? = null,
        customBaseUrl: String = AiProvider.CUSTOM.defaultBaseUrl,
        expectJson: Boolean = false,
    ): ProviderReply = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (provider.requiresKey && trimmedKey.isEmpty()) {
            return@withContext ProviderReply.Error("no_key", "Add a ${provider.shortName} API key in Settings.")
        }
        val baseUrl = resolveBaseUrl(provider, customBaseUrl)
        val effectiveModel = model.removePrefix("models/").trim().ifBlank { AiModelCatalog.defaultModelFor(provider) }

        val request = when (provider) {
            AiProvider.GEMINI -> buildGeminiRequest(baseUrl, trimmedKey, effectiveModel, systemPrompt, userPrompt, imageJpegBase64, expectJson)
            AiProvider.OPENAI -> buildOpenAiRequest("$baseUrl/chat/completions", trimmedKey, effectiveModel, systemPrompt, userPrompt, imageJpegBase64, expectJson)
            AiProvider.CLAUDE -> buildClaudeRequest("$baseUrl/messages", trimmedKey, effectiveModel, systemPrompt, userPrompt, imageJpegBase64)
            AiProvider.CUSTOM -> {
                val urlCheck = KeyValidator.validateBaseUrl(baseUrl)
                if (!urlCheck.valid) return@withContext ProviderReply.Error("bad_url", urlCheck.message ?: "Invalid Custom API URL.")
                buildOpenAiRequest("$baseUrl/chat/completions", trimmedKey, effectiveModel, systemPrompt, userPrompt, imageJpegBase64, expectJson)
            }
        }

        runCatching {
            http.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val code = response.code
                    Diag.w("ai[${provider.id}]: HTTP $code")
                    if (code == 400 && expectJson && (provider == AiProvider.OPENAI || provider == AiProvider.CUSTOM)) {
                        // Retry without response_format in case custom server rejects json_object schema.
                        val fallbackReq = buildOpenAiRequest(
                            url = "$baseUrl/chat/completions",
                            apiKey = trimmedKey,
                            model = effectiveModel,
                            systemPrompt = systemPrompt,
                            userPrompt = userPrompt,
                            imageJpegBase64 = imageJpegBase64,
                            expectJson = false,
                        )
                        http.newCall(fallbackReq).execute().use { retryResp ->
                            val retryBody = retryResp.body?.string().orEmpty()
                            if (retryResp.isSuccessful) {
                                val text = extractText(provider, retryBody)
                                return@use if (text.isNotBlank()) ProviderReply.Ok(text) else ProviderReply.Error("empty", "Empty response from ${provider.shortName}.")
                            }
                        }
                    }
                    return@use ProviderReply.Error("http_$code", httpFailureMessage(provider, code, rawBody))
                }
                val text = extractText(provider, rawBody)
                if (text.isBlank()) {
                    ProviderReply.Error("parse", "Couldn't read a response from ${provider.shortName}.")
                } else {
                    ProviderReply.Ok(text)
                }
            }
        }.getOrElse { err ->
            Diag.w("ai[${provider.id}]: ${err.javaClass.simpleName}")
            ProviderReply.Error("network", "Could not reach ${provider.shortName}. Check your internet connection.")
        }
    }

    private fun probeModelsEndpoint(
        provider: AiProvider,
        url: String,
        headers: Map<String, String>,
        startedAt: Long,
    ): ProviderConnectionResult {
        val reqBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        return runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use ProviderConnectionResult(false, provider, httpFailureMessage(provider, resp.code, body))
                }
                val models = AiModelCatalog.parseDiscoveredModels(provider, body)
                val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val fallback = if (models.isEmpty()) AiModelCatalog.curatedModels(provider) else models
                ProviderConnectionResult(
                    connected = true,
                    provider = provider,
                    message = "Connected (${latency} ms) · ${fallback.size} models available",
                    discoveredModels = fallback,
                    latencyMs = latency,
                )
            }
        }.getOrElse {
            ProviderConnectionResult(false, provider, "Network error connecting to ${provider.shortName}.")
        }
    }

    private fun probeClaudeMessages(baseUrl: String, key: String, model: String, startedAt: Long): ProviderConnectionResult {
        val req = buildClaudeRequest(
            url = "$baseUrl/messages",
            apiKey = key,
            model = model,
            systemPrompt = "",
            userPrompt = "Reply with ok",
            imageJpegBase64 = null,
            maxTokens = 8,
        )
        return runCatching {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    ProviderConnectionResult(false, AiProvider.CLAUDE, httpFailureMessage(AiProvider.CLAUDE, resp.code, body))
                } else {
                    val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                    ProviderConnectionResult(
                        connected = true,
                        provider = AiProvider.CLAUDE,
                        message = "Connected (${latency} ms) · Claude Messages verified",
                        discoveredModels = AiModelCatalog.curatedModels(AiProvider.CLAUDE),
                        latencyMs = latency,
                    )
                }
            }
        }.getOrElse {
            ProviderConnectionResult(false, AiProvider.CLAUDE, "Network error connecting to Anthropic Claude.")
        }
    }

    private fun probeCustomChat(baseUrl: String, key: String, model: String, startedAt: Long): ProviderConnectionResult {
        val req = buildOpenAiRequest(
            url = "$baseUrl/chat/completions",
            apiKey = key,
            model = model,
            systemPrompt = "",
            userPrompt = "Reply with ok",
            imageJpegBase64 = null,
            expectJson = false,
            maxTokens = 8,
        )
        return runCatching {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    ProviderConnectionResult(false, AiProvider.CUSTOM, httpFailureMessage(AiProvider.CUSTOM, resp.code, body))
                } else {
                    val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                    ProviderConnectionResult(
                        connected = true,
                        provider = AiProvider.CUSTOM,
                        message = "Connected (${latency} ms) · Chat completions verified",
                        discoveredModels = AiModelCatalog.curatedModels(AiProvider.CUSTOM),
                        latencyMs = latency,
                    )
                }
            }
        }.getOrElse {
            ProviderConnectionResult(false, AiProvider.CUSTOM, "Network error reaching custom API endpoint.")
        }
    }

    companion object {
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun resolveBaseUrl(provider: AiProvider, customBaseUrl: String): String =
            if (provider == AiProvider.CUSTOM) customBaseUrl.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl }
            else provider.defaultBaseUrl

        internal fun buildGeminiRequest(
            baseUrl: String,
            apiKey: String,
            model: String,
            systemPrompt: String,
            userPrompt: String,
            imageJpegBase64: String?,
            expectJson: Boolean,
        ): Request {
            val parts = JSONArray().put(JSONObject().put("text", userPrompt))
            if (!imageJpegBase64.isNullOrBlank()) {
                parts.put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject().put("mime_type", "image/jpeg").put("data", imageJpegBase64),
                    ),
                )
            }
            val genCfg = JSONObject().put("temperature", 0.15)
            if (expectJson) genCfg.put("responseMimeType", "application/json")
            val body = JSONObject().apply {
                if (systemPrompt.isNotBlank()) {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                }
                put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                put("generationConfig", genCfg)
            }
            return Request.Builder()
                .url("$baseUrl/models/$model:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
        }

        internal fun buildOpenAiRequest(
            url: String,
            apiKey: String,
            model: String,
            systemPrompt: String,
            userPrompt: String,
            imageJpegBase64: String?,
            expectJson: Boolean,
            maxTokens: Int = 1024,
        ): Request {
            val messages = JSONArray()
            if (systemPrompt.isNotBlank()) {
                messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
            }
            if (imageJpegBase64.isNullOrBlank()) {
                messages.put(JSONObject().put("role", "user").put("content", userPrompt))
            } else {
                val contentArr = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", userPrompt))
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageJpegBase64").put("detail", "high")),
                    )
                messages.put(JSONObject().put("role", "user").put("content", contentArr))
            }
            val body = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("temperature", 0.15)
                .put("max_tokens", maxTokens)
            if (expectJson) {
                body.put("response_format", JSONObject().put("type", "json_object"))
            }
            return Request.Builder()
                .url(url)
                .apply {
                    if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
                }
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
        }

        internal fun buildClaudeRequest(
            url: String,
            apiKey: String,
            model: String,
            systemPrompt: String,
            userPrompt: String,
            imageJpegBase64: String?,
            maxTokens: Int = 1024,
        ): Request {
            val contentArr = JSONArray()
            if (!imageJpegBase64.isNullOrBlank()) {
                contentArr.put(
                    JSONObject()
                        .put("type", "image")
                        .put(
                            "source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", "image/jpeg")
                                .put("data", imageJpegBase64),
                        ),
                )
            }
            contentArr.put(JSONObject().put("type", "text").put("text", userPrompt))
            val body = JSONObject().apply {
                put("model", model)
                put("max_tokens", maxTokens)
                if (systemPrompt.isNotBlank()) put("system", systemPrompt)
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArr)))
            }
            return Request.Builder()
                .url(url)
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
        }

        internal fun extractText(provider: AiProvider, rawJson: String): String = runCatching {
            val root = JSONObject(rawJson)
            when (provider) {
                AiProvider.GEMINI -> {
                    val parts = root.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts") ?: return@runCatching ""
                    buildString {
                        for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty())
                    }
                }
                AiProvider.OPENAI, AiProvider.CUSTOM -> {
                    val msg = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: return@runCatching ""
                    val content = msg.opt("content")
                    when (content) {
                        is String -> content
                        is JSONArray -> buildString {
                            for (i in 0 until content.length()) {
                                append(content.optJSONObject(i)?.optString("text").orEmpty())
                            }
                        }
                        else -> msg.optString("content")
                    }
                }
                AiProvider.CLAUDE -> {
                    val arr = root.optJSONArray("content") ?: return@runCatching ""
                    buildString {
                        for (i in 0 until arr.length()) {
                            val block = arr.optJSONObject(i) ?: continue
                            if (block.optString("type") == "text") append(block.optString("text"))
                        }
                    }
                }
            }
        }.getOrDefault("")

        internal fun httpFailureMessage(provider: AiProvider, code: Int, rawBody: String = ""): String {
            val serverMsg = runCatching {
                JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
            }.getOrDefault("").take(140)
            return when (code) {
                401, 403 -> "${provider.shortName} rejected the API key. Check your key in Settings."
                404 -> "Selected ${provider.shortName} model or endpoint was not found."
                429 -> "${provider.shortName} rate limit or quota reached. Try again shortly."
                else -> if (serverMsg.isNotBlank()) "${provider.shortName} ($code): $serverMsg" else "${provider.shortName} returned HTTP $code."
            }
        }
    }
}
