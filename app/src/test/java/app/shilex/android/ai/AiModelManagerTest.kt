package app.shilex.android.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModelManagerTest {

    @Test
    fun everyProviderHasDefaultAndCuratedModels() {
        AiProvider.entries.forEach { provider ->
            val defaultId = AiModelCatalog.defaultModelFor(provider)
            assertTrue("Expected non-blank default model for $provider", defaultId.isNotBlank())
            val curated = AiModelCatalog.curatedModels(provider)
            assertTrue("Expected curated models for $provider", curated.isNotEmpty())
        }
    }

    @Test
    fun capabilitiesDifferPerModelInsteadOfAssumingUniformSupport() {
        val geminiLive = AiModelCatalog.detectCapabilities(AiProvider.GEMINI, "gemini-3.1-flash-live-preview")
        assertTrue(geminiLive.voiceInteraction)
        assertTrue(geminiLive.imageUnderstanding)
        assertTrue(geminiLive.screenAnalysis)
        assertTrue(geminiLive.toolCalling)

        val geminiFlash = AiModelCatalog.detectCapabilities(AiProvider.GEMINI, "gemini-2.5-flash")
        assertFalse(geminiFlash.voiceInteraction)
        assertTrue(geminiFlash.imageUnderstanding)
        assertTrue(geminiFlash.screenAnalysis)

        val gpt4o = AiModelCatalog.detectCapabilities(AiProvider.OPENAI, "gpt-4o")
        assertTrue(gpt4o.textUnderstanding)
        assertTrue(gpt4o.imageUnderstanding)
        assertTrue(gpt4o.screenAnalysis)
        assertTrue(gpt4o.toolCalling)
        assertFalse(gpt4o.voiceInteraction)

        val gpt35 = AiModelCatalog.detectCapabilities(AiProvider.OPENAI, "gpt-3.5-turbo")
        assertTrue(gpt35.textUnderstanding)
        assertFalse(gpt35.imageUnderstanding)
        assertFalse(gpt35.screenAnalysis)
        assertTrue(gpt35.toolCalling)

        val claudeSonnet = AiModelCatalog.detectCapabilities(AiProvider.CLAUDE, "claude-sonnet-4-20250514")
        assertTrue(claudeSonnet.imageUnderstanding)
        assertTrue(claudeSonnet.screenAnalysis)
        assertTrue(claudeSonnet.toolCalling)
        assertFalse(claudeSonnet.voiceInteraction)

        val deepseekText = AiModelCatalog.detectCapabilities(AiProvider.CUSTOM, "deepseek/deepseek-chat")
        assertTrue(deepseekText.textUnderstanding)
        assertFalse(deepseekText.imageUnderstanding)
        assertFalse(deepseekText.screenAnalysis)
    }

    @Test
    fun discoversOpenAiAndCustomModelsWithModalities() {
        val openAiJson = """
            {"data":[
              {"id":"gpt-4o"},
              {"id":"gpt-3.5-turbo"},
              {"id":"text-embedding-3-large"}
            ]}
        """.trimIndent()
        val openAiModels = AiModelCatalog.parseDiscoveredModels(AiProvider.OPENAI, openAiJson)
        assertEquals(listOf("gpt-4o", "gpt-3.5-turbo"), openAiModels.map { it.id })

        val customJson = """
            {"data":[
              {"id":"acme/my-vision-model","architecture":{"input_modalities":["text","image"]}},
              {"id":"acme/my-text-model","architecture":{"input_modalities":["text"]}}
            ]}
        """.trimIndent()
        val customModels = AiModelCatalog.parseDiscoveredModels(AiProvider.CUSTOM, customJson)
        assertTrue(customModels.first { it.id == "acme/my-vision-model" }.capabilities.imageUnderstanding)
        assertFalse(customModels.first { it.id == "acme/my-text-model" }.capabilities.imageUnderstanding)
    }

    @Test
    fun validatesAndMasksApiKeysSafely() {
        assertFalse(KeyValidator.validateApiKey(AiProvider.GEMINI, "bad").valid)
        assertFalse(KeyValidator.validateApiKey(AiProvider.GEMINI, "sk-wrong-prefix-1234567890").valid)
        assertTrue(KeyValidator.validateApiKey(AiProvider.GEMINI, "AIzaSyD-ExampleValidGeminiKey12345").valid)

        assertFalse(KeyValidator.validateApiKey(AiProvider.OPENAI, "AIzaNotOpenAi1234567890").valid)
        assertTrue(KeyValidator.validateApiKey(AiProvider.OPENAI, "sk-proj-example1234567890").valid)

        assertFalse(KeyValidator.validateApiKey(AiProvider.CLAUDE, "sk-openai-1234567890").valid)
        assertTrue(KeyValidator.validateApiKey(AiProvider.CLAUDE, "sk-ant-api03-example1234567890").valid)

        // Custom API allows blank key (for local Ollama/vLLM servers)
        assertTrue(KeyValidator.validateApiKey(AiProvider.CUSTOM, "").valid)
        assertTrue(KeyValidator.validateBaseUrl("https://openrouter.ai/api/v1").valid)
        assertFalse(KeyValidator.validateBaseUrl("ftp://bad.example.com").valid)

        val masked = KeyValidator.mask("AIzaSyDExampleSecretKey9988")
        assertTrue(masked.startsWith("AIza"))
        assertTrue(masked.endsWith("9988"))
        assertFalse("SecretKey" in masked)
    }

    @Test
    fun extractsTextRepliesFromAllFourProviders() {
        val geminiResp = """{"candidates":[{"content":{"parts":[{"text":"Hello from Gemini"}]}}]}"""
        assertEquals("Hello from Gemini", AiProviderClient.extractText(AiProvider.GEMINI, geminiResp))

        val openAiResp = """{"choices":[{"message":{"content":"Hello from OpenAI"}}]}"""
        assertEquals("Hello from OpenAI", AiProviderClient.extractText(AiProvider.OPENAI, openAiResp))
        assertEquals("Hello from OpenAI", AiProviderClient.extractText(AiProvider.CUSTOM, openAiResp))

        val claudeResp = """{"content":[{"type":"text","text":"Hello from Claude"}]}"""
        assertEquals("Hello from Claude", AiProviderClient.extractText(AiProvider.CLAUDE, claudeResp))
    }
}
