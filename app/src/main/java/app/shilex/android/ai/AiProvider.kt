package app.shilex.android.ai

import app.shilex.android.data.LiveModels
import app.shilex.android.data.Settings
import org.json.JSONObject

/**
 * Supported AI model providers with real HTTP integrations in RIKA.
 * No simulated or disabled placeholder providers are included.
 */
enum class AiProvider(
    val id: String,
    val displayName: String,
    val shortName: String,
    val defaultBaseUrl: String,
    val helpUrl: String,
    val keyLabel: String,
    val keyHint: String,
    val requiresKey: Boolean = true,
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        shortName = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        helpUrl = "https://aistudio.google.com/apikey",
        keyLabel = "Gemini API key",
        keyHint = "AIza...",
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        shortName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        helpUrl = "https://platform.openai.com/api-keys",
        keyLabel = "OpenAI API key",
        keyHint = "sk-...",
    ),
    CLAUDE(
        id = "claude",
        displayName = "Anthropic Claude",
        shortName = "Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        helpUrl = "https://console.anthropic.com/settings/keys",
        keyLabel = "Anthropic API key",
        keyHint = "sk-ant-...",
    ),
    CUSTOM(
        id = "custom",
        displayName = "Compatible Custom API",
        shortName = "Custom API",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        helpUrl = "",
        keyLabel = "API key (optional for local servers)",
        keyHint = "sk-... or Bearer token",
        requiresKey = false,
    ),
    ;

    companion object {
        fun fromId(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

/**
 * Actual capabilities supported by a specific model rather than assuming every model
 * supports vision, voice, and tool calling equally.
 */
data class ModelCapabilities(
    val textUnderstanding: Boolean,
    val imageUnderstanding: Boolean,
    val screenAnalysis: Boolean,
    val voiceInteraction: Boolean,
    val toolCalling: Boolean,
    val voiceNote: String = "",
) {
    fun summaryBadges(): List<Pair<String, Boolean>> = listOf(
        "Text Understanding" to textUnderstanding,
        "Image Understanding" to imageUnderstanding,
        "Screen Analysis" to screenAnalysis,
        "Voice Interaction" to voiceInteraction,
        "Tool Calling" to toolCalling,
    )
}

data class AiModelInfo(
    val id: String,
    val displayName: String,
    val provider: AiProvider,
    val capabilities: ModelCapabilities,
    val note: String = "",
)

object AiModelCatalog {

    fun defaultModelFor(provider: AiProvider): String = when (provider) {
        AiProvider.GEMINI -> Settings.DEFAULT_VISION_MODEL
        AiProvider.OPENAI -> "gpt-4o"
        AiProvider.CLAUDE -> "claude-sonnet-4-20250514"
        AiProvider.CUSTOM -> "openai/gpt-4o-mini"
    }

    fun curatedModels(provider: AiProvider): List<AiModelInfo> = when (provider) {
        AiProvider.GEMINI -> listOf(
            Settings.DEFAULT_VISION_MODEL,
            "gemini-2.5-pro",
            "gemini-2.0-flash",
            Settings.DEFAULT_MODEL,
        ).distinct().map { modelInfo(AiProvider.GEMINI, it) }

        AiProvider.OPENAI -> listOf(
            "gpt-4o",
            "gpt-4o-mini",
            "gpt-4.1",
            "gpt-4.1-mini",
            "o4-mini",
            "gpt-3.5-turbo",
        ).map { modelInfo(AiProvider.OPENAI, it) }

        AiProvider.CLAUDE -> listOf(
            "claude-sonnet-4-20250514",
            "claude-3-7-sonnet-20250219",
            "claude-3-5-sonnet-latest",
            "claude-3-5-haiku-latest",
        ).map { modelInfo(AiProvider.CLAUDE, it) }

        AiProvider.CUSTOM -> listOf(
            "openai/gpt-4o-mini",
            "openai/gpt-4o",
            "anthropic/claude-3.5-sonnet",
            "meta-llama/llama-3.2-11b-vision-instruct",
            "deepseek/deepseek-chat",
        ).map { modelInfo(AiProvider.CUSTOM, it) }
    }

    fun modelInfo(
        provider: AiProvider,
        modelId: String,
        declaredMethods: Set<String> = emptySet(),
        metadataModalities: Set<String> = emptySet(),
    ): AiModelInfo {
        val cleanId = modelId.removePrefix("models/").trim()
        val caps = detectCapabilities(provider, cleanId, declaredMethods, metadataModalities)
        val note = when {
            provider == AiProvider.GEMINI && caps.voiceInteraction -> "Gemini Live native voice + vision"
            provider == AiProvider.GEMINI -> "Fast multimodal Gemini model; uses RIKA STT/TTS for voice"
            !caps.imageUnderstanding -> "Text & tools only — screen shots fall back to Accessibility text"
            else -> "Multimodal vision & tool-calling; voice via RIKA STT/TTS"
        }
        return AiModelInfo(
            id = cleanId,
            displayName = cleanId,
            provider = provider,
            capabilities = caps,
            note = note,
        )
    }

    fun detectCapabilities(
        provider: AiProvider,
        modelId: String,
        declaredMethods: Set<String> = emptySet(),
        metadataModalities: Set<String> = emptySet(),
    ): ModelCapabilities {
        val lower = modelId.removePrefix("models/").trim().lowercase()
        return when (provider) {
            AiProvider.GEMINI -> {
                val isEmbedding = "embedding" in lower
                val isTts = lower.endsWith("-tts") || "-tts" in lower
                val isImageGen = "imagen" in lower || "veo" in lower || "-image" in lower
                val isNativeVoice = "bidiGenerateContent" in declaredMethods ||
                    "live" in lower ||
                    "native-audio" in lower
                val supportsVision = !isEmbedding && !isTts
                val supportsText = !isEmbedding && !isImageGen
                val supportsTools = supportsText && !isImageGen
                ModelCapabilities(
                    textUnderstanding = supportsText,
                    imageUnderstanding = supportsVision,
                    screenAnalysis = supportsText && supportsVision,
                    voiceInteraction = isNativeVoice,
                    toolCalling = supportsTools,
                    voiceNote = if (isNativeVoice) "Native live audio" else "Voice via Phone STT + RIKA TTS",
                )
            }

            AiProvider.OPENAI -> {
                val isAudio = "audio" in lower || "realtime" in lower
                val isNonChat = "whisper" in lower || "tts" in lower || "embedding" in lower || "dall-e" in lower || "moderation" in lower
                val isVisionCapable = !isNonChat && (
                    "gpt-4o" in lower ||
                        "gpt-4.1" in lower ||
                        "gpt-4.5" in lower ||
                        "gpt-5" in lower ||
                        "o4" in lower ||
                        "o3" in lower ||
                        "vision" in lower ||
                        "gpt-4-turbo" in lower
                    ) && !lower.startsWith("o3-mini")
                val supportsTools = !isNonChat && !lower.startsWith("o1-mini") && !lower.startsWith("o1-preview")
                ModelCapabilities(
                    textUnderstanding = !isNonChat,
                    imageUnderstanding = isVisionCapable,
                    screenAnalysis = isVisionCapable,
                    voiceInteraction = isAudio,
                    toolCalling = supportsTools,
                    voiceNote = if (isAudio) "Native audio model" else "Voice via Phone STT + RIKA TTS",
                )
            }

            AiProvider.CLAUDE -> {
                val isLegacy = lower.startsWith("claude-2") || "instant" in lower
                val vision = !isLegacy && "claude-" in lower
                ModelCapabilities(
                    textUnderstanding = true,
                    imageUnderstanding = vision,
                    screenAnalysis = vision,
                    voiceInteraction = false,
                    toolCalling = !isLegacy,
                    voiceNote = "Voice via Phone STT + RIKA TTS",
                )
            }

            AiProvider.CUSTOM -> {
                val isAudio = "audio" in lower || "realtime" in lower
                val isEmbedding = "embed" in lower || "rerank" in lower || "whisper" in lower
                val hasModalityVision = "image" in metadataModalities || "vision" in metadataModalities
                val nameSignalsVision = listOf(
                    "vision", "-vl", "_vl", "vl-", "gpt-4o", "gpt-4.1", "gpt-5",
                    "gemini", "claude-3", "claude-sonnet-4", "claude-opus-4",
                    "pixtral", "llava", "internvl", "gemma-3", "molmo", "o4-mini",
                ).any { it in lower }
                val vision = !isEmbedding && (hasModalityVision || nameSignalsVision)
                val tools = !isEmbedding && "deepseek-reasoner" !in lower && "r1" !in lower
                ModelCapabilities(
                    textUnderstanding = !isEmbedding,
                    imageUnderstanding = vision,
                    screenAnalysis = !isEmbedding && vision,
                    voiceInteraction = isAudio,
                    toolCalling = tools,
                    voiceNote = if (isAudio) "Native audio" else "Voice via Phone STT + RIKA TTS",
                )
            }
        }
    }

    /** Parses `/v1/models` responses from Gemini, OpenAI, Anthropic, or OpenAI-compatible Custom APIs. */
    fun parseDiscoveredModels(provider: AiProvider, json: String): List<AiModelInfo> {
        if (provider == AiProvider.GEMINI) {
            val liveSet = LiveModels.rank(json).toSet()
            val visionList = LiveModels.rankVision(json)
            val methodsById = extractGeminiMethods(json)
            val combined = (visionList + liveSet.toList()).distinct()
            if (combined.isEmpty()) return emptyList()
            return combined.map { id ->
                modelInfo(provider, id, declaredMethods = methodsById[id].orEmpty())
            }
        }
        val array = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull() ?: return emptyList()
        val seen = LinkedHashSet<String>()
        val items = mutableListOf<AiModelInfo>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty() || !seen.add(id)) continue
            if (provider == AiProvider.OPENAI && !isUsefulOpenAiChatModel(id)) continue
            val modalities = extractModalities(obj)
            items += modelInfo(provider, id, metadataModalities = modalities)
        }
        return when (provider) {
            AiProvider.OPENAI -> items.sortedBy { openAiPriority(it.id) }
            AiProvider.CLAUDE -> items.sortedBy { claudePriority(it.id) }
            else -> items.take(40)
        }
    }

    private fun extractGeminiMethods(json: String): Map<String, Set<String>> {
        val arr = runCatching { JSONObject(json).optJSONArray("models") }.getOrNull() ?: return emptyMap()
        return buildMap {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("name").removePrefix("models/").trim()
                val methodsArr = obj.optJSONArray("supportedGenerationMethods") ?: continue
                val methods = (0 until methodsArr.length()).mapNotNull { idx ->
                    methodsArr.optString(idx).takeIf { it.isNotBlank() }
                }.toSet()
                put(id, methods)
            }
        }
    }

    private fun extractModalities(obj: JSONObject): Set<String> {
        val arch = obj.optJSONObject("architecture")
        val inputMods = arch?.optJSONArray("input_modalities") ?: obj.optJSONArray("input_modalities")
        if (inputMods != null) {
            return (0 until inputMods.length()).map { inputMods.optString(it).lowercase() }.toSet()
        }
        val modality = arch?.optString("modality").orEmpty().lowercase()
        return if ("image" in modality) setOf("image") else emptySet()
    }

    private fun isUsefulOpenAiChatModel(id: String): Boolean {
        val l = id.lowercase()
        val allowed = l.startsWith("gpt-4") || l.startsWith("gpt-5") || l.startsWith("o3") || l.startsWith("o4") ||
            l.startsWith("o1") || l.startsWith("gpt-3.5-turbo") || l.startsWith("chatgpt-4o")
        val excluded = "realtime" in l || "transcribe" in l || "tts" in l || "search" in l || "instruct" in l || "image" in l
        return allowed && !excluded
    }

    private fun openAiPriority(id: String): Int = when {
        id == "gpt-4o" -> 0
        id == "gpt-4o-mini" -> 1
        id.startsWith("gpt-4.1") -> 2
        id.startsWith("gpt-5") -> 3
        id.startsWith("o4") -> 4
        id.startsWith("gpt-4o") -> 5
        else -> 10
    }

    private fun claudePriority(id: String): Int = when {
        "sonnet-4" in id -> 0
        "3-7-sonnet" in id -> 1
        "3-5-sonnet" in id -> 2
        "3-5-haiku" in id -> 3
        "opus-4" in id -> 4
        else -> 10
    }
}
