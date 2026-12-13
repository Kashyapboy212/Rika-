package app.shilex.android.local

/** A spoken yes or no to a question JARVIS asked, in English, Hindi and Hinglish. Pure; unit-tested. */
object YesNo {
    fun yes(said: String): Boolean = YES.matches(clean(said))

    fun no(said: String): Boolean = NO.matches(clean(said))

    private fun clean(said: String) =
        HindiWords.latin(said).lowercase().replace("हाँ", "haan").replace("हां", "haan").replace("नहीं", "nahi")
            .replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim()

    private val YES = Regex(
        "^(yes|yeah|yep|yup|ya|haan|han|haa|ha|haanji|haan ji|ji|ji haan|ok|okay|sure|please|yes please|do it|" +
            "turn it on|switch it on|on karo|chalu karo|kar do|karo|haan karo|haan kar do|theek hai|thik hai)$",
    )
    private val NO = Regex("^(no|nope|nah|nahi|nahin|na|mat karo|rehne do|rahne do|no thanks|cancel|don t|dont)$")
}
