package app.shilex.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveModelsTest {
    private fun model(name: String, vararg methods: String) =
        """{"name":"models/$name","supportedGenerationMethods":[${methods.joinToString(",") { "\"$it\"" }}]}"""

    private fun list(vararg models: String) = """{"models":[${models.joinToString(",")}]}"""

    @Test
    fun newestLiveModelFirst() {
        val json = list(
            model("gemini-3.1-flash-live-preview", "bidiGenerateContent"),
            model("gemini-2.5-flash-native-audio-preview-12-2025", "bidiGenerateContent"),
            model("gemini-3.8-live", "bidiGenerateContent"),
            model("gemini-3.8-live-extended-thinking", "bidiGenerateContent"),
            model("gemini-3.5-transcribe-live", "bidiGenerateContent"),
            model("gemini-4-pro", "generateContent"),
            model("gemini-flash-latest", "generateContent"),
        )
        assertEquals(
            listOf("gemini-3.8-live", "gemini-3.1-flash-live-preview", "gemini-2.5-flash-native-audio-preview-12-2025"),
            LiveModels.rank(json),
        )
    }

    @Test
    fun aFutureModelWinsWithoutAnAppUpdate() {
        val json = list(model("gemini-3.8-live", "bidiGenerateContent"), model("gemini-4.1-live-preview", "bidiGenerateContent"))
        assertEquals("gemini-4.1-live-preview", LiveModels.rank(json).first())
    }

    @Test
    fun stableBeforePreviewAtTheSameVersion() {
        val json = list(model("gemini-live-2.5-flash-preview", "bidiGenerateContent"), model("gemini-live-2.5-flash", "bidiGenerateContent"))
        assertEquals(listOf("gemini-live-2.5-flash", "gemini-live-2.5-flash-preview"), LiveModels.rank(json))
    }

    @Test
    fun badReplyGivesNothing() {
        assertEquals(emptyList<String>(), LiveModels.rank("not json"))
        assertEquals(emptyList<String>(), LiveModels.rankVision("not json"))
        assertEquals(3008, LiveModels.version("gemini-3.8-live"))
        assertEquals(4000, LiveModels.version("gemini-4-live"))
    }

    @Test
    fun visionModelRankingPrefersFastestNewestFlashAndSkipsAudioTts() {
        val json = list(
            model("gemini-2.5-pro", "generateContent"),
            model("gemini-2.0-flash", "generateContent"),
            model("gemini-2.5-flash", "generateContent"),
            model("gemini-2.5-flash-lite", "generateContent"),
            model("gemini-2.5-flash-preview", "generateContent"),
            model("gemini-2.5-flash-preview-tts", "generateContent"),
            model("gemini-2.5-flash-image", "generateContent"),
            model("gemini-3.1-flash-live-preview", "bidiGenerateContent"),
            model("gemini-embedding-001", "embedContent"),
        )
        assertEquals(
            listOf("gemini-2.5-flash", "gemini-2.5-flash-preview", "gemini-2.5-flash-lite", "gemini-2.0-flash", "gemini-2.5-pro"),
            LiveModels.rankVision(json),
        )
    }
}
