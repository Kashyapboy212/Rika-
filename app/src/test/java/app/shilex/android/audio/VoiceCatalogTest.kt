package app.shilex.android.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCatalogTest {
    private val sampleVoices = listOf(
        AndroidVoiceInfo("en-in-x-ena-local", "en", "IN", quality = 400, latency = 200, networkRequired = false),
        AndroidVoiceInfo("en-in-x-enc-local", "en", "IN", quality = 400, latency = 200, networkRequired = false),
        AndroidVoiceInfo("en-in-x-end-local", "en", "IN", quality = 400, latency = 200, networkRequired = false),
        AndroidVoiceInfo("en-in-x-ene-network", "en", "IN", quality = 500, latency = 400, networkRequired = true),
        AndroidVoiceInfo("hi-in-x-hia-local", "hi", "IN", quality = 400, latency = 200, networkRequired = false),
        AndroidVoiceInfo("hi-in-x-hic-local", "hi", "IN", quality = 400, latency = 200, networkRequired = false),
        AndroidVoiceInfo("hi-in-x-hib-local", "hi", "IN", quality = 400, latency = 200, networkRequired = false),
        AndroidVoiceInfo("hi-in-x-hid-network", "hi", "IN", quality = 500, latency = 350, networkRequired = true, features = setOf("notInstalled")),
    )

    @Test
    fun exposesAllSixRequestedVoiceStyles() {
        assertEquals(
            listOf(
                "Natural Female",
                "Friendly Female",
                "Professional Female",
                "Cute Female",
                "Deep Female",
                "Natural Male",
            ),
            RikaVoice.entries.map { it.title },
        )
        assertEquals(RikaVoice.NATURAL_FEMALE, RikaVoice.DEFAULT)
    }

    @Test
    fun matchesGenderAndLocaleAndPrefersInstalledOfflineVoices() {
        assertEquals("en-in-x-ena-local", VoiceSelector.selectBest(sampleVoices, RikaVoice.NATURAL_FEMALE, SpokenLanguage.ENGLISH, online = false))
        assertEquals("en-in-x-enc-local", VoiceSelector.selectBest(sampleVoices, RikaVoice.FRIENDLY_FEMALE, SpokenLanguage.ENGLISH, online = false))
        assertEquals("en-in-x-end-local", VoiceSelector.selectBest(sampleVoices, RikaVoice.NATURAL_MALE, SpokenLanguage.ENGLISH, online = false))
        assertEquals("hi-in-x-hia-local", VoiceSelector.selectBest(sampleVoices, RikaVoice.NATURAL_FEMALE, SpokenLanguage.HINDI, online = false))
        assertEquals("hi-in-x-hib-local", VoiceSelector.selectBest(sampleVoices, RikaVoice.NATURAL_MALE, SpokenLanguage.HINDI, online = false))
        assertNotEquals("hi-in-x-hid-network", VoiceSelector.selectBest(sampleVoices, RikaVoice.PROFESSIONAL_FEMALE, SpokenLanguage.HINDI, online = true))
    }

    @Test
    fun clampsVoiceParametersAndDifferentiatesProfiles() {
        val extremeLow = VoiceConfig(RikaVoice.DEEP_FEMALE, speechRate = 0.1f, pitch = 0.1f, volume = 0.0f)
        val extremeHigh = VoiceConfig(RikaVoice.CUTE_FEMALE, speechRate = 4.0f, pitch = 4.0f, volume = 2.0f)
        assertEquals(VoiceConfig.MIN_RATE, extremeLow.effectiveRate(), 1e-5f)
        assertEquals(VoiceConfig.MIN_PITCH, extremeLow.effectivePitch(), 1e-5f)
        assertEquals(VoiceConfig.MIN_VOLUME, extremeLow.clampedVolume, 1e-5f)
        assertEquals(VoiceConfig.MAX_RATE, extremeHigh.effectiveRate(), 1e-5f)
        assertEquals(VoiceConfig.MAX_PITCH, extremeHigh.effectivePitch(), 1e-5f)
        assertEquals(VoiceConfig.MAX_VOLUME, extremeHigh.clampedVolume, 1e-5f)

        val cutePitch = VoiceConfig(RikaVoice.CUTE_FEMALE).effectivePitch()
        val deepPitch = VoiceConfig(RikaVoice.DEEP_FEMALE).effectivePitch()
        assertTrue(cutePitch > deepPitch)
        assertTrue(VoiceConfig(RikaVoice.NATURAL_FEMALE).effectiveRate(SpokenLanguage.HINDI) < VoiceConfig(RikaVoice.NATURAL_FEMALE).effectiveRate(SpokenLanguage.ENGLISH))
    }

    @Test
    fun previewsAdaptToLanguageSetting() {
        val cfg = VoiceConfig(RikaVoice.FRIENDLY_FEMALE)
        assertTrue(cfg.previewSample("hi").contains("रीका"))
        assertTrue(cfg.previewSample("hinglish").contains("Namaste"))
        assertTrue(cfg.previewSample("en").contains("friendly female"))
    }

    @Test
    fun mapsIdsAndLegacyVoicesSafely() {
        RikaVoice.entries.forEach { assertEquals(it, RikaVoice.fromId(it.id)) }
        assertEquals(RikaVoice.NATURAL_MALE, RikaVoice.fromLegacyGeminiVoice("Puck"))
        assertEquals(RikaVoice.DEFAULT, RikaVoice.fromLegacyGeminiVoice("unknown"))
    }
}
