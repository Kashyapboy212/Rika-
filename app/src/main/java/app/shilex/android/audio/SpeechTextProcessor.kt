package app.shilex.android.audio

import app.shilex.android.assistant.Languages
import java.util.Locale

/** Detected spoken language bucket used to select natural Indian voices and pronunciation rules. */
enum class SpokenLanguage(val localeTag: String) {
    ENGLISH("en-IN"),
    HINDI("hi-IN"),
    HINGLISH("hi-IN");

    fun toLocale(): Locale = when (this) {
        ENGLISH -> Locale("en", "IN")
        HINDI -> Locale("hi", "IN")
        // Indian English handles mixed Latin Hindi + English words smoothly on Android TTS;
        // Cloud TTS uses hi-IN Neural2/WaveNet voices which excel at code-switched Hinglish.
        HINGLISH -> Locale("en", "IN")
    }
}

/** One safe, bounded utterance slice belonging to logical response part [partIndex]. */
data class SpeechChunk(
    val text: String,
    val language: SpokenLanguage,
    val partIndex: Int,
)

/**
 * Pure text pipeline for RIKA AI speech output:
 * 1. Detects English, Hindi (Devanagari), or Hinglish (romanized Hindi mixed with English).
 * 2. Strips markdown clutter and collapses jerky punctuation to eliminate robotic pauses.
 * 3. Normalizes numbers, currency, temperatures, units, and common assistant spellings.
 * 4. Splits long replies at natural sentence/clause boundaries so Android TTS never truncates them.
 */
object SpeechTextProcessor {
    const val DEFAULT_MAX_CHARS = 220
    private const val MIN_MERGE_CHARS = 48

    private val MARKDOWN_LINKS = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val URLS = Regex("""https?://\S+""")
    private val MARKDOWN_DECOR = Regex("""[*_`~#>]+""")
    private val BULLET_PREFIX = Regex("""(?m)^\s*[-•·]\s+""")
    private val MULTIPLE_NEWLINES = Regex("""\n{2,}""")
    private val SINGLE_NEWLINE = Regex("""\s*\n\s*""")
    private val ELLIPSIS = Regex("""\.{2,}|…+""")
    private val REPEATED_PUNCT = Regex("""([!?।])\1+""")
    private val DASH_PAUSE = Regex("""\s*[—–]\s*""")
    private val PIPE_OR_SLASH = Regex("""\s+\|\s+""")
    private val WHITESPACE = Regex("""[ \t]{2,}""")
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([,.;:!?।])""")
    private val RUPEES = Regex("""₹\s*(\d[\d,]*(?:\.\d+)?)""")
    private val DOLLARS = Regex("""\$\s*(\d[\d,]*(?:\.\d+)?)""")
    private val DEGREES_C = Regex("""(-?\d+(?:\.\d+)?)\s*°\s*[Cc]\b""")
    private val DEGREES_F = Regex("""(-?\d+(?:\.\d+)?)\s*°\s*[Ff]\b""")
    private val PERCENT = Regex("""(\d+(?:\.\d+)?)\s*%""")
    private val EXACT_HOUR_TIME = Regex("""\b(\d{1,2}):00\s*([AaPp])\.?[Mm]\.?\b""")
    private val ATTACHED_AM_PM = Regex("""\b(\d{1,2}(?::\d{2})?)\s*([AaPp])\.?[Mm]\.?\b""")
    private val KM_UNIT = Regex("""\b(\d+(?:\.\d+)?)\s*km\b""", RegexOption.IGNORE_CASE)
    private val INDIAN_COMMAS = Regex("""\b\d{1,2}(?:,\d{2})*,\d{3}\b""")
    private val WESTERN_COMMAS = Regex("""\b\d{1,3}(?:,\d{3})+\b""")
    private val ALL_CAPS_RIKA_AI = Regex("""\bRIKA\s+AI\b""")
    private val ALL_CAPS_RIKA = Regex("""\bRIKA\b""")
    private val WIFI = Regex("""\bWi-?Fi\b""", RegexOption.IGNORE_CASE)
    private val LATIN_WORD = Regex("""[a-zA-Z']+""")
    private val SENTENCE_SPLIT = Regex("""(?<=[.!?।])\s+""")
    private val CLAUSE_SPLIT = Regex("""(?<=[,;:])\s+""")

    // Unambiguous romanized Hindi words unlikely to appear in ordinary English sentences.
    private val STRONG_HINGLISH = setOf(
        "namaste", "namaskar", "dhanyawad", "dhanyavaad", "shukriya", "kripya", "kripaya",
        "baje", "kholo", "kholdo", "batao", "bataiye", "bataye", "mausam", "samay", "gaana",
        "theek", "thik", "nahi", "nahin", "haan", "accha", "achha", "zaroor", "madad",
        "waapas", "wapas", "subah", "shaam", "dopahar", "raat", "sawal", "jawab", "karo",
        "kardo", "karna", "dijiye", "lijiye", "boliye", "chaliye", "chalu", "jalao", "badhao",
        "ghatao", "dheere", "kyunki", "kitna", "kitne", "kitni", "kaise", "kaisa", "kaisi",
        "kahan", "bahut", "thoda", "bilkul", "samajh", "suno", "ruko", "tayyar", "taiyaar",
        "aaram", "poora", "pura", "bolungi", "bolunga", "sunai", "degi", "hoga", "hogi",
        "aapka", "aapki", "aapke", "tumhara", "tumhari", "mera", "meri", "mere", "hoon",
        "kya", "hain", "abhi", "aaj", "kal", "neeche", "niche", "upar", "peeche", "piche",
        "phir", "fir", "lekin", "yaar", "bhai", "dost", "mummy", "papa", "bina", "ruke",
    )

    // Short supporting words counted only alongside at least one other Hinglish cue.
    private val SOFT_HINGLISH = setOf(
        "hai", "ho", "aur", "main", "mein", "aap", "tum", "hum", "woh", "yeh",
        "ka", "ki", "ke", "ko", "se", "pe", "ji", "bas", "kam", "band", "bandh", "tez", "sab", "kuch",
    )

    /** Detects whether [text] should be voiced as Hindi, Hinglish, or English. */
    fun detectLanguage(text: String, preferredSetting: String = Languages.AUTO): SpokenLanguage {
        val trimmed = text.trim()
        val normalizedPref = Languages.normalize(preferredSetting)
        if (trimmed.isEmpty()) {
            return when (normalizedPref) {
                "hi" -> SpokenLanguage.HINDI
                Languages.HINGLISH -> SpokenLanguage.HINGLISH
                else -> SpokenLanguage.ENGLISH
            }
        }
        var devanagari = 0
        var latin = 0
        for (ch in trimmed) {
            when {
                ch in '\u0900'..'\u097F' -> devanagari++
                ch in 'a'..'z' || ch in 'A'..'Z' -> latin++
            }
        }
        val totalLetters = devanagari + latin
        if (totalLetters == 0) {
            // Pure numbers, times, or punctuation inherit the user's explicit language setting.
            return when (normalizedPref) {
                "hi" -> SpokenLanguage.HINDI
                Languages.HINGLISH -> SpokenLanguage.HINGLISH
                else -> SpokenLanguage.ENGLISH
            }
        }
        if (devanagari > 0 && devanagari.toFloat() / totalLetters >= 0.22f) {
            return SpokenLanguage.HINDI
        }

        val words = LATIN_WORD.findAll(trimmed).map { it.value.lowercase() }.toList()
        if (words.isNotEmpty()) {
            val strongHits = words.count { it in STRONG_HINGLISH }
            val softHits = words.count { it in SOFT_HINGLISH }
            if (strongHits >= 1 || (softHits >= 2 && (softHits.toFloat() / words.size) >= 0.28f)) {
                return SpokenLanguage.HINGLISH
            }
        }
        return if (normalizedPref == Languages.HINGLISH && words.size <= 3 && words.any { it in SOFT_HINGLISH }) {
            SpokenLanguage.HINGLISH
        } else {
            SpokenLanguage.ENGLISH
        }
    }

    /** Cleans and normalizes [raw] for smooth, natural speech without robotic gaps. */
    fun prepareForSpeech(raw: String, language: SpokenLanguage): String {
        if (raw.isBlank()) return ""
        var text = raw
        text = MARKDOWN_LINKS.replace(text, "$1")
        text = URLS.replace(text, if (language == SpokenLanguage.HINDI) "लिंक" else "link")
        text = BULLET_PREFIX.replace(text, "")
        text = MARKDOWN_DECOR.replace(text, "")
        text = MULTIPLE_NEWLINES.replace(text, if (language == SpokenLanguage.HINDI) "। " else ". ")
        text = SINGLE_NEWLINE.replace(text, ", ")
        text = ELLIPSIS.replace(text, ", ")
        text = REPEATED_PUNCT.replace(text, "$1")
        text = DASH_PAUSE.replace(text, ", ")
        text = PIPE_OR_SLASH.replace(text, ", ")
        text = ALL_CAPS_RIKA_AI.replace(text, "Rika A I")
        text = ALL_CAPS_RIKA.replace(text, "Rika")
        text = WIFI.replace(text, "Wi Fi")

        // Normalize comma-grouped numbers (including Indian 1,00,000 format) so TTS reads them fluently.
        text = INDIAN_COMMAS.replace(text) { it.value.replace(",", "") }
        text = WESTERN_COMMAS.replace(text) { it.value.replace(",", "") }

        val rupeeWord = when (language) {
            SpokenLanguage.HINDI -> "रुपये"
            SpokenLanguage.HINGLISH -> "rupees"
            SpokenLanguage.ENGLISH -> "rupees"
        }
        val percentWord = if (language == SpokenLanguage.HINDI) "प्रतिशत" else "percent"
        val celsiusWord = if (language == SpokenLanguage.HINDI) "डिग्री सेल्सियस" else "degrees Celsius"
        val fahrenheitWord = if (language == SpokenLanguage.HINDI) "डिग्री फ़ारेनहाइट" else "degrees Fahrenheit"
        val kmWord = if (language == SpokenLanguage.HINDI) "किलोमीटर" else "kilometres"

        text = RUPEES.replace(text, "$1 $rupeeWord")
        text = DOLLARS.replace(text, "$1 dollars")
        text = DEGREES_C.replace(text, "$1 $celsiusWord")
        text = DEGREES_F.replace(text, "$1 $fahrenheitWord")
        text = PERCENT.replace(text, "$1 $percentWord")
        text = KM_UNIT.replace(text, "$1 $kmWord")
        text = EXACT_HOUR_TIME.replace(text) { m -> "${m.groupValues[1]} ${m.groupValues[2].uppercase()}M" }
        text = ATTACHED_AM_PM.replace(text) { m -> "${m.groupValues[1]} ${m.groupValues[2].uppercase()}M" }

        // Smooth stray duplicate separators left after stripping markdown or bullets.
        text = text.replace(Regex(""",\s*[.,।]+"""), ". ")
        text = text.replace(Regex("""\.\s*,+"""), ". ")
        text = text.replace(Regex("""।\s*[.,।]+"""), "। ")
        text = SPACE_BEFORE_PUNCT.replace(text, "$1")
        text = WHITESPACE.replace(text, " ")
        return text.trim().trimStart(',', ';', ':').trim()
    }

    /** Splits a single response into natural, bounded [SpeechChunk]s with per-chunk language detection. */
    fun splitIntoChunks(
        text: String,
        preferredSetting: String = Languages.AUTO,
        maxChunkChars: Int = DEFAULT_MAX_CHARS,
        partIndex: Int = 0,
    ): List<SpeechChunk> {
        val limit = maxChunkChars.coerceAtLeast(40)
        val overallLang = detectLanguage(text, preferredSetting)
        val cleaned = prepareForSpeech(text, overallLang)
        if (cleaned.isEmpty()) return emptyList()

        val sentences = SENTENCE_SPLIT.split(cleaned).map(String::trim).filter(String::isNotEmpty)
        val rawSegments = buildList {
            for (sentence in sentences) {
                if (sentence.length <= limit) {
                    add(sentence)
                } else {
                    addAll(splitLongSentence(sentence, limit))
                }
            }
        }

        // Merge tiny consecutive sentences of the same language to avoid artificial pauses between clips.
        val merged = mutableListOf<SpeechChunk>()
        for (segment in rawSegments) {
            val lang = detectSegmentLanguage(segment, overallLang, preferredSetting)
            val prev = merged.lastOrNull()
            if (
                prev != null &&
                prev.language == lang &&
                (prev.text.length < MIN_MERGE_CHARS || segment.length < MIN_MERGE_CHARS) &&
                prev.text.length + 1 + segment.length <= limit
            ) {
                merged[merged.lastIndex] = prev.copy(text = "${prev.text} $segment")
            } else {
                merged += SpeechChunk(text = segment, language = lang, partIndex = partIndex)
            }
        }
        return merged
    }

    /** Plans multi-part speech (such as notification briefings) while keeping each chunk tagged with its part index. */
    fun planParts(
        parts: List<String>,
        preferredSetting: String = Languages.AUTO,
        maxChunkChars: Int = DEFAULT_MAX_CHARS,
    ): List<SpeechChunk> = parts.flatMapIndexed { index, part ->
        splitIntoChunks(part, preferredSetting = preferredSetting, maxChunkChars = maxChunkChars, partIndex = index)
    }

    private fun detectSegmentLanguage(
        segment: String,
        overallLang: SpokenLanguage,
        preferredSetting: String,
    ): SpokenLanguage {
        val detected = detectLanguage(segment, preferredSetting)
        // Keep short continuation phrases inside a Hinglish reply aligned so the voice doesn't flip mid-thought.
        if (overallLang == SpokenLanguage.HINGLISH && detected == SpokenLanguage.ENGLISH && segment.length < 40) {
            return SpokenLanguage.HINGLISH
        }
        return detected
    }

    private fun splitLongSentence(sentence: String, limit: Int): List<String> {
        val clauses = CLAUSE_SPLIT.split(sentence).map(String::trim).filter(String::isNotEmpty)
        val out = mutableListOf<String>()
        var current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                out += current.toString().trim()
                current = StringBuilder()
            }
        }

        for (clause in clauses) {
            if (clause.length > limit) {
                flush()
                out += splitByWords(clause, limit)
            } else if (current.isEmpty()) {
                current.append(clause)
            } else if (current.length + 1 + clause.length <= limit) {
                current.append(' ').append(clause)
            } else {
                flush()
                current.append(clause)
            }
        }
        flush()
        return out
    }

    private fun splitByWords(text: String, limit: Int): List<String> {
        val words = text.split(' ').filter(String::isNotEmpty)
        val out = mutableListOf<String>()
        var current = StringBuilder()
        for (word in words) {
            if (word.length > limit) {
                if (current.isNotEmpty()) {
                    out += current.toString()
                    current = StringBuilder()
                }
                var start = 0
                while (start < word.length) {
                    val end = (start + limit).coerceAtMost(word.length)
                    out += word.substring(start, end)
                    start = end
                }
            } else if (current.isEmpty()) {
                current.append(word)
            } else if (current.length + 1 + word.length <= limit) {
                current.append(' ').append(word)
            } else {
                out += current.toString()
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }
}
