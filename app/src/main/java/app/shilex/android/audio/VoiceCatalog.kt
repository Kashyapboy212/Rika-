package app.shilex.android.audio

import app.shilex.android.assistant.Languages

/** Broad voice timbre used to rank installed Android TextToSpeech voices accurately. */
enum class VoiceGender { Female, Male }

/**
 * Curated RIKA AI voice styles mapped consistently across Android TTS voice matching,
 * Gemini Live prebuilt voices, and optional Google Cloud Text-to-Speech Neural/WaveNet voices.
 */
enum class RikaVoice(
    val id: String,
    val title: String,
    val description: String,
    val gender: VoiceGender,
    val geminiVoice: String,
    val cloudVoiceEnIn: String,
    val cloudVoiceHiIn: String,
    val rateMultiplier: Float,
    val pitchMultiplier: Float,
    val androidHintsEn: List<String>,
    val androidHintsHi: List<String>,
    val stylePrompt: String,
) {
    NATURAL_FEMALE(
        id = "natural_female",
        title = "Natural Female",
        description = "Soft and realistic.",
        gender = VoiceGender.Female,
        geminiVoice = "Aoede",
        cloudVoiceEnIn = "en-IN-Neural2-A",
        cloudVoiceHiIn = "hi-IN-Neural2-A",
        rateMultiplier = 0.96f,
        pitchMultiplier = 1.03f,
        androidHintsEn = listOf("en-in-x-ena", "en-in-x-enc", "en-in-x-ahp", "sfg", "female"),
        androidHintsHi = listOf("hi-in-x-hia", "hi-in-x-hic", "hi-in-x-cfn", "female"),
        stylePrompt = "Use a soft, natural, realistic female conversational tone.",
    ),
    FRIENDLY_FEMALE(
        id = "friendly_female",
        title = "Friendly Female",
        description = "Warm conversational voice.",
        gender = VoiceGender.Female,
        geminiVoice = "Kore",
        cloudVoiceEnIn = "en-IN-Neural2-D",
        cloudVoiceHiIn = "hi-IN-Neural2-D",
        rateMultiplier = 0.98f,
        pitchMultiplier = 1.07f,
        androidHintsEn = listOf("en-in-x-enc", "en-in-x-ena", "en-us-x-tpf", "sfg", "female"),
        androidHintsHi = listOf("hi-in-x-hic", "hi-in-x-hia", "hi-in-x-hid", "female"),
        stylePrompt = "Use a warm, friendly, welcoming conversational tone.",
    ),
    PROFESSIONAL_FEMALE(
        id = "professional_female",
        title = "Professional Female",
        description = "Clear assistant voice.",
        gender = VoiceGender.Female,
        geminiVoice = "Leda",
        cloudVoiceEnIn = "en-IN-Wavenet-A",
        cloudVoiceHiIn = "hi-IN-Wavenet-A",
        rateMultiplier = 1.00f,
        pitchMultiplier = 1.00f,
        androidHintsEn = listOf("en-in-x-ahp", "en-in-x-ena", "en-gb-x-gba", "female"),
        androidHintsHi = listOf("hi-in-x-hid", "hi-in-x-hia", "female"),
        stylePrompt = "Use a poised, crisp, clear professional assistant tone.",
    ),
    CUTE_FEMALE(
        id = "cute_female",
        title = "Cute Female",
        description = "Gentle and expressive.",
        gender = VoiceGender.Female,
        geminiVoice = "Zephyr",
        cloudVoiceEnIn = "en-IN-Wavenet-D",
        cloudVoiceHiIn = "hi-IN-Wavenet-D",
        rateMultiplier = 1.00f,
        pitchMultiplier = 1.15f,
        androidHintsEn = listOf("en-in-x-enc", "en-us-x-sfg", "en-in-x-ena", "female"),
        androidHintsHi = listOf("hi-in-x-hic", "hi-in-x-hia", "hi-in-x-cfn", "female"),
        stylePrompt = "Use a gentle, bright, expressive, and cheerful female tone.",
    ),
    DEEP_FEMALE(
        id = "deep_female",
        title = "Deep Female",
        description = "Calm and mature.",
        gender = VoiceGender.Female,
        geminiVoice = "Autonoe",
        cloudVoiceEnIn = "en-IN-Wavenet-D",
        cloudVoiceHiIn = "hi-IN-Wavenet-A",
        rateMultiplier = 0.92f,
        pitchMultiplier = 0.89f,
        androidHintsEn = listOf("en-in-x-ahp", "en-gb-x-gbc", "en-in-x-ena", "female"),
        androidHintsHi = listOf("hi-in-x-hid", "hi-in-x-cfn", "hi-in-x-hia", "female"),
        stylePrompt = "Use a calm, steady, mature, lower-pitched female tone.",
    ),
    NATURAL_MALE(
        id = "natural_male",
        title = "Natural Male",
        description = "Clear natural voice.",
        gender = VoiceGender.Male,
        geminiVoice = "Puck",
        cloudVoiceEnIn = "en-IN-Neural2-B",
        cloudVoiceHiIn = "hi-IN-Neural2-B",
        rateMultiplier = 0.95f,
        pitchMultiplier = 0.92f,
        androidHintsEn = listOf("en-in-x-end", "en-in-x-ene", "en-us-x-iom", "en-gb-x-gbb", "male"),
        androidHintsHi = listOf("hi-in-x-hie", "hi-in-x-hib", "hi-in-x-cfp", "male"),
        stylePrompt = "Use a calm, clear, natural male conversational tone.",
    );

    fun cloudVoiceFor(language: SpokenLanguage): String = when (language) {
        SpokenLanguage.HINDI, SpokenLanguage.HINGLISH -> cloudVoiceHiIn
        SpokenLanguage.ENGLISH -> cloudVoiceEnIn
    }

    fun hintsFor(language: SpokenLanguage): List<String> = when (language) {
        SpokenLanguage.HINDI, SpokenLanguage.HINGLISH -> androidHintsHi
        SpokenLanguage.ENGLISH -> androidHintsEn
    }

    companion object {
        val DEFAULT: RikaVoice = NATURAL_FEMALE

        fun fromId(id: String?): RikaVoice? =
            id?.trim()?.let { raw -> entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } }

        fun fromLegacyGeminiVoice(voice: String?): RikaVoice =
            voice?.trim()?.let { raw -> entries.firstOrNull { it.geminiVoice.equals(raw, ignoreCase = true) } } ?: DEFAULT
    }
}

/** Persistent user voice controls clamped to natural, distortion-free bounds. */
data class VoiceConfig(
    val profile: RikaVoice = RikaVoice.DEFAULT,
    val speechRate: Float = DEFAULT_RATE,
    val pitch: Float = DEFAULT_PITCH,
    val volume: Float = DEFAULT_VOLUME,
    val useCloudTts: Boolean = false,
) {
    val clampedRate: Float get() = speechRate.coerceIn(MIN_RATE, MAX_RATE)
    val clampedPitch: Float get() = pitch.coerceIn(MIN_PITCH, MAX_PITCH)
    val clampedVolume: Float get() = volume.coerceIn(MIN_VOLUME, MAX_VOLUME)

    /** Effective Android / Cloud TTS speech rate combining the selected style and user slider. */
    fun effectiveRate(language: SpokenLanguage = SpokenLanguage.ENGLISH): Float {
        // Keep Hindi slightly unhurried so vowel endings and conjunct consonants stay clear.
        val langFactor = if (language == SpokenLanguage.HINDI) 0.96f else 1.0f
        return (clampedRate * profile.rateMultiplier * langFactor).coerceIn(MIN_RATE, MAX_RATE)
    }

    /** Effective Android / Cloud TTS pitch combining the selected style and user slider. */
    fun effectivePitch(): Float = (clampedPitch * profile.pitchMultiplier).coerceIn(MIN_PITCH, MAX_PITCH)

    /** Google Cloud TTS pitch offset in semitones relative to the neural base voice. */
    fun cloudPitchSemitones(): Double = ((effectivePitch() - 1.0f) * 8.0).coerceIn(-6.0, 6.0)

    /** Natural preview sentence tailored to the active reply language setting. */
    fun previewSample(replyLanguage: String): String = when (Languages.normalize(replyLanguage)) {
        "hi" -> "नमस्ते, मैं रीका हूँ। आपकी आवाज़ अब साफ, सहज और बिना रुके पूरी सुनाई देगी।"
        Languages.HINGLISH -> "Namaste, main Rika hoon. Main aapki madad ke liye tayyar hoon, aur poora jawab aaram se bolungi."
        else -> "Hi, I'm Rika. I'll speak clearly in this ${profile.title.lowercase()} style and finish every response smoothly."
    }

    companion object {
        const val MIN_RATE = 0.65f
        const val MAX_RATE = 1.45f
        const val DEFAULT_RATE = 0.96f

        const val MIN_PITCH = 0.75f
        const val MAX_PITCH = 1.35f
        const val DEFAULT_PITCH = 1.00f

        const val MIN_VOLUME = 0.10f
        const val MAX_VOLUME = 1.00f
        const val DEFAULT_VOLUME = 0.85f
    }
}

/** Lightweight snapshot of an installed Android [android.speech.tts.Voice] for pure unit-tested ranking. */
data class AndroidVoiceInfo(
    val name: String,
    val language: String,
    val country: String,
    val quality: Int,
    val latency: Int,
    val networkRequired: Boolean,
    val features: Set<String> = emptySet(),
)

/** Ranks installed Android TTS voices for [profile] and [language], preferring offline natural Indian voices. */
object VoiceSelector {
    private val KNOWN_FEMALE_TOKENS = listOf(
        "female", "woman", "sfg", "tpf", "ena", "enc", "ahp", "hia", "hic", "hid", "cfn", "gba", "gbc", "iob", "iog", "iol",
    )
    private val KNOWN_MALE_TOKENS = listOf(
        "male", "man", "end", "ene", "hib", "hie", "cfp", "iom", "iol-male", "gbb", "gbd", "tpd", "sfb", "rjs",
    )

    fun selectBest(
        candidates: Collection<AndroidVoiceInfo>,
        profile: RikaVoice,
        language: SpokenLanguage,
        online: Boolean,
    ): String? {
        if (candidates.isEmpty()) return null
        val targetLang = when (language) {
            SpokenLanguage.HINDI -> "hi"
            SpokenLanguage.HINGLISH -> "en" // Indian English neural voices mix English + romanized Hindi smoothly; hi-IN stays close fallback.
            SpokenLanguage.ENGLISH -> "en"
        }
        val preferredSecondaryLang = if (language == SpokenLanguage.HINGLISH) "hi" else null
        val hints = profile.hintsFor(language)

        return candidates
            .asSequence()
            .filter { voice ->
                val installed = voice.features.none { it.equals("notInstalled", ignoreCase = true) }
                val lang = voice.language.lowercase()
                val usableLang = lang == targetLang || lang == preferredSecondaryLang || (language == SpokenLanguage.HINDI && lang == "en")
                installed && usableLang && (online || !voice.networkRequired)
            }
            .maxByOrNull { voice -> score(voice, targetLang, preferredSecondaryLang, profile, hints, online) }
            ?.name
    }

    private fun score(
        voice: AndroidVoiceInfo,
        targetLang: String,
        secondaryLang: String?,
        profile: RikaVoice,
        hints: List<String>,
        online: Boolean,
    ): Int {
        var total = 0
        val lang = voice.language.lowercase()
        val country = voice.country.uppercase()
        val lowerName = voice.name.lowercase()
        val featureText = voice.features.joinToString(" ").lowercase()

        total += when {
            lang == targetLang && country == "IN" -> 500
            secondaryLang != null && lang == secondaryLang && country == "IN" -> 470
            lang == targetLang -> 360
            secondaryLang != null && lang == secondaryLang -> 330
            else -> 120
        }

        // Prefer local voices so playback never stalls on slow or flickering mobile networks.
        total += if (!voice.networkRequired) 140 else if (online) 40 else -1_000

        // Reward profile-specific preferred voice identifiers in priority order.
        val hintIndex = hints.indexOfFirst { hint -> lowerName.contains(hint) || featureText.contains(hint) }
        if (hintIndex >= 0) total += (180 - hintIndex * 25).coerceAtLeast(40)

        // Match gender reliably so female profiles avoid male voices and vice versa.
        val detectedGender = inferGender(lowerName, featureText)
        if (detectedGender != null) {
            total += if (detectedGender == profile.gender) 160 else -180
        }

        // Favor higher synthesis quality and responsive start latency (Android scale: 100..500).
        total += (voice.quality / 10).coerceIn(0, 60)
        total += ((500 - voice.latency) / 25).coerceIn(0, 20)
        if (lowerName.contains("neural") || lowerName.contains("wavenet") || lowerName.contains("local")) {
            total += 35
        }
        return total
    }

    private fun inferGender(lowerName: String, featureText: String): VoiceGender? {
        val combined = "$lowerName $featureText"
        // Check "female" before "male" because "female" contains the substring "male".
        if (Regex("\\bfemale\\b").containsMatchIn(combined)) return VoiceGender.Female
        if (Regex("\\bmale\\b").containsMatchIn(combined)) return VoiceGender.Male
        val parts = lowerName.split('-', '_', '.', ' ').toSet()
        if (KNOWN_FEMALE_TOKENS.any { it in parts || lowerName.contains("-$it") }) return VoiceGender.Female
        if (KNOWN_MALE_TOKENS.any { it in parts || lowerName.contains("-$it") }) return VoiceGender.Male
        return null
    }
}
