package app.shilex.android.audio

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CloudTtsClientTest {
    @Test
    fun buildsValidSynthesisPayloadForHindiAndEnglish() {
        val config = VoiceConfig(profile = RikaVoice.FRIENDLY_FEMALE, speechRate = 1.0f, pitch = 1.05f, volume = 0.9f, useCloudTts = true)
        val hiJson = JSONObject(CloudTtsClient.buildRequestJson("नमस्ते दुनिया", SpokenLanguage.HINDI, config))
        assertEquals("hi-IN", hiJson.getJSONObject("voice").getString("languageCode"))
        assertEquals(RikaVoice.FRIENDLY_FEMALE.cloudVoiceHiIn, hiJson.getJSONObject("voice").getString("name"))
        assertEquals("LINEAR16", hiJson.getJSONObject("audioConfig").getString("audioEncoding"))
        assertEquals(CloudTtsClient.SAMPLE_RATE, hiJson.getJSONObject("audioConfig").getInt("sampleRateHertz"))

        val enJson = JSONObject(CloudTtsClient.buildRequestJson("Hello there", SpokenLanguage.ENGLISH, config))
        assertEquals("en-IN", enJson.getJSONObject("voice").getString("languageCode"))
        assertEquals(RikaVoice.FRIENDLY_FEMALE.cloudVoiceEnIn, enJson.getJSONObject("voice").getString("name"))
    }

    @Test
    fun stripsRiffWavHeaderIncludingExtraSubchunks() {
        val pcm = ByteArray(16) { (it + 1).toByte() }
        val wav = ByteBuffer.allocate(12 + 8 + 16 + 8 + 4 + 8 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray())
            .putInt(36 + 12 + pcm.size)
            .put("WAVE".toByteArray())
            .put("fmt ".toByteArray())
            .putInt(16)
            .put(ByteArray(16))
            .put("JUNK".toByteArray())
            .putInt(4)
            .putInt(0)
            .put("data".toByteArray())
            .putInt(pcm.size)
            .put(pcm)
            .array()
        assertArrayEquals(pcm, CloudTtsClient.stripWavHeader(wav))
        assertArrayEquals(pcm, CloudTtsClient.stripWavHeader(pcm))
    }
}
