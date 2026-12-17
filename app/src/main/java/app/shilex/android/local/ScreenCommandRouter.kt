package app.shilex.android.local

import app.shilex.android.wake.WakePhrase

/**
 * Pure intent matcher for voice commands targeting RIKA's Screen Understanding and
 * phone-control agent in English, Hindi, and Hinglish.
 */
sealed interface ScreenVoiceIntent {
    val promptQuestion: String

    data object DescribeScreen : ScreenVoiceIntent {
        override val promptQuestion = "Describe clearly what is currently on my phone screen and what I can do next."
    }

    data object SummarizeScreen : ScreenVoiceIntent {
        override val promptQuestion = "Give a concise summary of the visible page or screen content."
    }

    data object ExplainScreen : ScreenVoiceIntent {
        override val promptQuestion = "Explain the visible text, message, or content on this screen in simple terms."
    }

    data class AskScreen(override val promptQuestion: String) : ScreenVoiceIntent

    data object StartScreenAssist : ScreenVoiceIntent {
        override val promptQuestion = ""
    }

    data object StopScreenAssist : ScreenVoiceIntent {
        override val promptQuestion = ""
    }
}

object ScreenCommandRouter {

    fun match(alternatives: List<String>): ScreenVoiceIntent? =
        alternatives.firstNotNullOfOrNull(::match)

    fun match(raw: String): ScreenVoiceIntent? {
        val clean = normalize(raw)
        if (clean.isEmpty()) return null

        if (STOP_SCREEN.matches(clean)) return ScreenVoiceIntent.StopScreenAssist
        if (START_SCREEN.matches(clean)) return ScreenVoiceIntent.StartScreenAssist
        if (SUMMARIZE_SCREEN.containsMatchIn(clean)) return ScreenVoiceIntent.SummarizeScreen
        if (EXPLAIN_TEXT.containsMatchIn(clean)) return ScreenVoiceIntent.ExplainScreen
        if (DESCRIBE_SCREEN.containsMatchIn(clean)) return ScreenVoiceIntent.DescribeScreen
        if (GENERIC_SCREEN_QUESTION.containsMatchIn(clean)) {
            return ScreenVoiceIntent.AskScreen(raw.trim())
        }
        return null
    }

    internal fun normalize(raw: String): String {
        val latin = HindiWords.latin(WakePhrase.normalizeHindiName(raw)).lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        var s = " $latin "
        for (lead in WakePhrase.LEADS + listOf("hey shilex", "shilex")) {
            if (s.startsWith(" $lead ")) {
                s = s.removePrefix(" $lead")
                break
            }
        }
        s = WakePhrase.stripTrailingPadded(s)
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private val STOP_SCREEN = Regex(
        "^(stop|close|off|band karo|band) (live )?(screen understanding|screen assistant|screen capture|screen vision|screen)$" +
            "|^(screen understanding|screen assistant|screen) (stop|off|band karo|band)$",
    )

    private val START_SCREEN = Regex(
        "^(start|begin|on|chalu karo|shuru karo|open) (live )?(screen understanding|screen assistant|screen analysis)$" +
            "|^(screen understanding|screen assistant) (start|on|chalu karo|shuru karo)$",
    )

    private val SUMMARIZE_SCREEN = Regex(
        "\\b(summarize|summary|saransh|mukhya baatein)\\b.*\\b(page|screen|article|content|is page|this page)\\b" +
            "|\\b(is page|this page|page|screen)\\b.*\\b(ka summary|summary batao|summary|summarize|short me batao|short mein)\\b",
    )

    private val EXPLAIN_TEXT = Regex(
        "\\b(explain|samjhao|samjha|meaning|matlab)\\b.*\\b(this text|text|is text|screen|message|error|content|yeh|ye)\\b" +
            "|\\b(is text|this text|screen text)\\b.*\\b(ko samjhao|samjhao|explain|batao)\\b",
    )

    private val DESCRIBE_SCREEN = Regex(
        "\\b(screen par kya hai|screen pe kya hai|screen me kya hai|screen mein kya hai|screen pe kya dikh raha|" +
            "what is on my screen|whats on my screen|what s on my screen|what is on the screen|whats on the screen|" +
            "read screen|read my screen|analyze screen|analyse screen|screen dekho|screen padho|screen check karo)\\b",
    )

    private val GENERIC_SCREEN_QUESTION = Regex(
        "\\b(on my screen|on the screen|is screen par|screen par|screen pe)\\b.*\\b(what|which|where|how|why|kya|kaun|kahan|kaise)\\b",
    )
}
