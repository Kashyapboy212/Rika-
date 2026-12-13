package app.shilex.android.notify

/** Briefing requests and follow-ups, English, Hindi and Hinglish. Pure; unit-tested. */
object BriefingTalk {
    sealed interface Ask {
        /** A briefing of new items, all selected apps or one app (by spoken name). */
        data class Brief(val app: String? = null) : Ask
        data class ReadNumber(val n: Int) : Ask
        data class More(val app: String) : Ask
        data object Repeat : Ask
    }

    fun match(raw: String, inBriefing: Boolean): Ask? {
        val cleaned = app.shilex.android.local.HindiWords.latin(app.shilex.android.wake.WakePhrase.normalizeHindiName(raw))
            .lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        val s = app.shilex.android.wake.WakePhrase.stripLeading(cleaned)
        if (BRIEF.matches(s)) return Ask.Brief()
        (BRIEF_APP.matchEntire(s) ?: BRIEF_APP_HI.matchEntire(s))?.groupValues?.get(1)?.trim()
            ?.takeIf { it !in setOf("my", "all", "the", "new", "sab", "mere") }?.let { return Ask.Brief(it) }
        if (!inBriefing) return null
        READ.matchEntire(s)?.let { m -> ORDINALS[m.groupValues[1]]?.let { return Ask.ReadNumber(it) } }
        MORE.matchEntire(s)?.let { return Ask.More(it.groupValues[1].trim()) }
        if (REPEAT.matches(s)) return Ask.Repeat
        return null
    }

    private val BRIEF = Regex(
        "^(summari[sz]e (my )?notifications|read (my )?notifications|what are my notifications|any (new )?notifications|" +
            "(sirf |only )?new notifications( batao)?|notifications batao|kya important aaya hai|kya aaya hai|kya naya aaya hai|" +
            "sirf new notifications batao|naye notifications batao)$",
    )
    private val BRIEF_APP = Regex("^(?:summari[sz]e|read) (?:my )?([a-z ]+?) (?:notifications|messages)$")
    private val BRIEF_APP_HI = Regex("^([a-z ]+?) (?:ka|ke|ki) (?:summary|notifications?|messages?) batao$")
    private val READ = Regex("^(?:read|tell me|batao|padho)? ?(?:the )?([a-z0-9]+) (?:one|wala|wali|item|notification|message)(?: padho| batao)?$")
    private val MORE = Regex("^(?:tell me more about|more about|read all from|aur batao) ([a-z ]+?)(?: ke baare mein)?$")
    private val REPEAT = Regex("^(repeat|read that again|say that again|phir se batao|dobara batao|again)$")
    private val ORDINALS = mapOf(
        "first" to 1, "1st" to 1, "1" to 1, "pehla" to 1, "pehli" to 1, "second" to 2, "2nd" to 2, "2" to 2, "doosra" to 2, "dusra" to 2,
        "doosri" to 2, "dusri" to 2, "third" to 3, "3rd" to 3, "3" to 3, "teesra" to 3, "tisra" to 3, "teesri" to 3,
    )
}
