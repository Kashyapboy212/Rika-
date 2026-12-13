package app.shilex.android.local

/**
 * Turns Devanagari command words and Hindi number words into the Latin Hinglish the routers
 * match ("पीछे जाओ" → "peeche jao", "तीन दबाओ" → "3 dabao"). Recognisers return either script
 * for the same speech, so both must work. Pure and unit-tested.
 */
object HindiWords {
    private val WORDS = mapOf(
        "पीछे" to "peeche", "पिछे" to "peeche", "जाओ" to "jao", "जाइए" to "jao", "जाएं" to "jao", "चलो" to "chalo",
        "वापस" to "wapas", "होम" to "home", "घर" to "ghar", "नंबर" to "number", "नम्बर" to "number", "नंबरों" to "number",
        "दिखाओ" to "dikhao", "दिखाइए" to "dikhao", "दिखा" to "dikha", "छुपाओ" to "chhupao", "छिपाओ" to "chhupao",
        "हटाओ" to "hatao", "हटा" to "hata", "दबाओ" to "dabao", "दबाइए" to "dabao", "दबा" to "daba", "ऊपर" to "upar",
        "नीचे" to "neeche", "स्क्रॉल" to "scroll", "स्क्रोल" to "scroll", "करो" to "karo", "करें" to "karo", "कर" to "kar",
        "दो" to "do", "कैंसल" to "cancel", "रद्द" to "radd", "बंद" to "band", "ग्रिड" to "grid", "जाली" to "grid",
        "यूट्यूब" to "youtube", "खोलो" to "kholo", "खोलिए" to "kholo", "चलाओ" to "chalao", "वीडियो" to "video",
        "हैंड्स" to "hands", "फ्री" to "free", "रुको" to "ruko", "बस" to "bas", "पे" to "pe", "पर" to "par",
        "और" to "aur", "टैप" to "tap", "बैक" to "back", "गो" to "go", "शो" to "show", "हाइड" to "hide",
        "स्किप" to "skip", "स्कीप" to "skip", "ऐड" to "ad", "एड" to "ad", "ऐड्स" to "ads", "एड्स" to "ads", "विज्ञापन" to "vigyapan",
        "सुनना" to "sunna", "मत" to "mat", "सुनो" to "suno", "चुनो" to "chuno",
        "हो" to "ho", "बन्द" to "band", "फिर" to "phir", "फ़िर" to "phir", "उसके" to "uske", "बाद" to "baad",
    )

    /** Hindi number words, Latin and Devanagari. "do" (2) is handled by the number matcher only. */
    val NUMBERS: Map<String, Int> = buildMap {
        val latin = listOf(
            "ek", "do", "teen", "char", "paanch", "chhe", "saat", "aath", "nau", "das",
            "gyarah", "barah", "terah", "chaudah", "pandrah", "solah", "satrah", "atharah", "unnees", "bees",
        )
        latin.forEachIndexed { i, w -> put(w, i + 1) }
        listOf("ik" to 1, "teen" to 3, "chaar" to 4, "panch" to 5, "paach" to 5, "chah" to 6, "che" to 6, "chheh" to 6,
            "sat" to 7, "ath" to 8, "dus" to 10, "gyara" to 11, "bara" to 12, "tera" to 13, "chauda" to 14,
            "pandra" to 15, "sola" to 16, "satra" to 17, "athara" to 18, "unis" to 19, "bis" to 20).forEach { (w, n) -> put(w, n) }
        val devanagari = listOf(
            "एक", "दो", "तीन", "चार", "पांच", "छह", "सात", "आठ", "नौ", "दस",
            "ग्यारह", "बारह", "तेरह", "चौदह", "पंद्रह", "सोलह", "सत्रह", "अठारह", "उन्नीस", "बीस",
        )
        devanagari.forEachIndexed { i, w -> put(w, i + 1) }
        put("पाँच", 5)
        put("छः", 6)
        put("छे", 6)
    }

    /** Devanagari digits and words → Latin; everything else unchanged. */
    fun latin(text: String): String {
        val s = CommandWords.latinDigits(text)
        return s.split(Regex("\\s+")).joinToString(" ") { word ->
            val bare = word.trim('।', ',', '.', '?', '!')
            when {
                bare in WORDS -> WORDS.getValue(bare)
                bare.any { it in 'ऀ'..'ॿ' } && bare in NUMBERS -> NUMBERS.getValue(bare).toString()
                else -> word
            }
        }
    }
}
