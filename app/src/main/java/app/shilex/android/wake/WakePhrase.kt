package app.shilex.android.wake

import org.json.JSONArray
import org.json.JSONObject

/**
 * The "Rika" wake word and its phonetic spelling variants, centralised in one place.
 * It only wakes RIKA AI: it is never proof of who is speaking (anyone, or a video, can say it),
 * so nothing sensitive is unlocked by it.
 */
object WakePhrase {
    /** What the user says and what the screens show. */
    const val PHRASE = "Rika"

    /** Lower-case canonical tokens of [PHRASE]. */
    val WORDS: List<String> = PHRASE.lowercase().split(" ")

    /**
     * Phonetic homophones of "Rika" verified present in the bundled Vosk Indian-English model
     * (`vosk-model-small-en-in-0.4/graph/Gr.fst`), where the literal spelling "rika" is OOV while
     * exact homophone "rica" (/riːkə/) and close variants are in vocabulary.
     */
    val VOSK_GRAMMAR_VARIANTS: List<String> = listOf("rica", "ryka", "riker", "ricker", "rikki")

    /** Accepted Latin spellings and pronunciation variants returned by offline or OS recognisers. */
    val NAME_VARIANTS: Set<String> = setOf(
        "rika", "rica", "reeka", "reka", "rekha", "rikka", "rieka", "ryka",
        "riker", "ricker", "ricca", "ricka", "reika", "rikah", "ricah", "rikki",
    )

    /** Common Devanagari transcriptions of "Rika" for Hindi and Hinglish speech recognition. */
    private val HINDI_NAME_REGEX = Regex("रीका|रिका|रेखा|रेका|रीखा|रिक्का")

    /** Openers that callers optionally say before "Rika". */
    private val GRAMMAR_OPENERS = listOf("hey", "hi", "ok", "okay", "hello")
    private val OPENERS = setOf("hey", "hi", "hay", "a", "ok", "okay", "he", "hello")

    /** Regex alternation matching any accepted Latin variant of "Rika" (longest first). */
    val NAME_PATTERN: String = NAME_VARIANTS.sortedByDescending { it.length }.joinToString("|")

    private val VARIANT_WORD_REGEX = Regex("\\b(?:$NAME_PATTERN)\\b")
    private val OPENER_PATTERN = OPENERS.sortedByDescending { it.length }.joinToString("|")
    private val TRAILING_REGEX = Regex(" (?:(?:$OPENER_PATTERN) )?(?:$NAME_PATTERN)(?: ai)? $")

    /** Leading address forms (longest first) dropped from spoken commands. */
    val LEADS: List<String> = buildList {
        for (variant in NAME_VARIANTS) {
            add(variant)
            add("$variant ai")
            for (opener in GRAMMAR_OPENERS) {
                add("$opener $variant")
                add("$opener $variant ai")
            }
        }
    }.distinct().sortedByDescending { it.length }

    /** Tokens that represent only the wake word / filler when splitting multi-step requests. */
    val NOISE_WORDS: Set<String> = OPENERS + NAME_VARIANTS + setOf("ai")

    fun isNameWord(word: String): Boolean = word.lowercase().trim('\'') in NAME_VARIANTS

    /** Normalises Devanagari transcriptions of "Rika" into canonical ASCII "rika". */
    fun normalizeHindiName(raw: String): String = raw.replace(HINDI_NAME_REGEX, "rika")

    /** Replaces accepted lower-case Latin pronunciation variants with canonical "rika". */
    fun replaceVariantsWithCanonical(lowerText: String): String = VARIANT_WORD_REGEX.replace(lowerText, "rika")

    /** Strips an optional leading opener + "Rika" variant from lower-case space-separated text. */
    fun stripLeading(lowerClean: String): String {
        var s = " ${lowerClean.trim()} "
        for (lead in LEADS) {
            if (s.startsWith(" $lead ")) {
                s = s.removePrefix(" $lead")
                break
            }
        }
        return s.trim()
    }

    /** Strips an optional trailing opener + "Rika" variant from space-padded lower-case text. */
    fun stripTrailingPadded(spacedLower: String): String = TRAILING_REGEX.replace(spacedLower, " ")

    /**
     * Compact Vosk grammar restricted to verified in-vocabulary phonetic variants of "Rika"
     * (alone or after a greeting opener) plus "[unk]" so unrelated speech maps to unknown.
     */
    fun grammar(): String = JSONArray(
        buildList {
            for (variant in VOSK_GRAMMAR_VARIANTS) {
                add(variant)
                for (opener in GRAMMAR_OPENERS) add("$opener $variant")
            }
            add("[unk]")
        },
    ).toString()

    /** True when a partial Vosk hypothesis begins with "Rika" (or an opener followed by "Rika"). */
    fun inPartial(partial: String): Boolean {
        val tokens = partial.lowercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        return isNameWord(tokens[0]) || (tokens.size >= 2 && tokens[0] in OPENERS && isNameWord(tokens[1]))
    }

    /** True when a Vosk JSON result contains a "Rika" match at or above [minConf]. */
    fun matches(resultJson: String, minConf: Double, needOpener: Boolean = false): Boolean =
        (confidence(resultJson, needOpener) ?: -1.0) >= minConf

    /** True if [text] addresses the assistant at the start of the utterance ("Rika, ..."). */
    fun addressed(text: String): Boolean {
        val words = normalizeHindiName(text).lowercase().replace(Regex("[^a-z ]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        return isNameWord(words[0]) || (words.size >= 2 && words[0] in OPENERS && isNameWord(words[1]))
    }

    /** True if [text] (what the command recogniser heard) is nothing but the wake word again. */
    fun onlyThePhrase(text: String): Boolean {
        val words = normalizeHindiName(text).lowercase().replace(Regex("[^a-z ]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.isNotEmpty() && words.size <= 3 && words.any(::isNameWord) && words.all { it in OPENERS || isNameWord(it) || it == "ai" }
    }

    /** The best word confidence of a valid "Rika" wake hit in a Vosk result, or null if absent. */
    fun confidence(resultJson: String, needOpener: Boolean = false): Double? {
        val words = runCatching { JSONObject(resultJson).optJSONArray("result") }.getOrNull() ?: return null
        val heard = (0 until words.length()).map { words.getJSONObject(it) }
        // Accept "Rika" directly at the start of the utterance, or right after an opener
        // ("hey/hi/ok/okay/hello rika"); ignore mid-sentence hits preceded by [unk].
        var best: Double? = null
        heard.forEachIndexed { i, w ->
            if (!isNameWord(w.optString("word"))) return@forEachIndexed
            val opener = i > 0 && heard[i - 1].optString("word").lowercase() in OPENERS
            if (!opener && (needOpener || i != 0)) return@forEachIndexed
            val conf = w.optDouble("conf", 0.0)
            if (best == null || conf > best) best = conf
        }
        return best
    }

    data class WakeHit(val word: String, val confidence: Double, val hasOpener: Boolean)

    /**
     * Evaluates a Vosk final/partial result against stricter wake-word thresholds so random
     * conversation, TV dialogue, or background music does not falsely activate RIKA.
     */
    fun evaluateVoskWake(resultJson: String, music: Boolean): WakeHit? {
        val words = runCatching { JSONObject(resultJson).optJSONArray("result") }.getOrNull() ?: return null
        if (words.length() == 0) return null
        val heard = (0 until words.length()).map { words.getJSONObject(it) }
        val unknownCount = heard.count { w ->
            val token = w.optString("word").lowercase().trim()
            token.isEmpty() || token == "[unk]"
        }
        // Multiple unknown words mean ongoing background speech/TV dialogue rather than addressing RIKA.
        if (unknownCount >= 2) return null

        var best: WakeHit? = null
        heard.forEachIndexed { i, w ->
            val word = w.optString("word")
            if (!isNameWord(word)) return@forEachIndexed
            val prev = if (i > 0) heard[i - 1] else null
            val hasOpener = prev != null && i == 1 && prev.optString("word").lowercase() in OPENERS
            // Accept only utterance-initial "Rika" or "<opener> Rika" at index 1.
            if (!hasOpener && i != 0) return@forEachIndexed

            val conf = w.optDouble("conf", 0.0)
            val openerConf = prev?.optDouble("conf", 0.0) ?: 1.0
            val minOpenerConf = if (music) MIN_OPENER_CONF_MUSIC else MIN_OPENER_CONF
            if (hasOpener && openerConf < minOpenerConf) return@forEachIndexed

            val minConf = when {
                unknownCount > 0 && music -> return@forEachIndexed
                unknownCount > 0 -> MIN_CONF_WITH_TRAILING_UNK
                music && hasOpener -> MIN_CONF_MUSIC_OPENER
                music -> MIN_CONF_MUSIC_NAME
                hasOpener -> MIN_CONF_QUIET_OPENER
                else -> MIN_CONF_QUIET_NAME
            }
            val currentBest = best
            if (conf >= minConf && (currentBest == null || conf > currentBest.confidence)) {
                best = WakeHit(word = word, confidence = conf, hasOpener = hasOpener)
            }
        }
        return best
    }

    private const val MIN_OPENER_CONF = 0.45
    private const val MIN_OPENER_CONF_MUSIC = 0.50
    private const val MIN_CONF_QUIET_OPENER = 0.62
    private const val MIN_CONF_QUIET_NAME = 0.72
    private const val MIN_CONF_MUSIC_OPENER = 0.72
    private const val MIN_CONF_MUSIC_NAME = 0.82
    private const val MIN_CONF_WITH_TRAILING_UNK = 0.78
}
