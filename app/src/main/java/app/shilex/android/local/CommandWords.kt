package app.shilex.android.local

/**
 * Voice navigation in India's main languages, in their own scripts (what recognisers return)
 * plus common Roman spellings: back, home, scroll down/up, show/hide numbers, cancel, "press",
 * and the numbers 1-20. English and Hindi/Hinglish are also handled by [NavRouter]'s rules.
 * Pure and unit-tested; a phrase not listed here goes on to the other rules (or Gemini).
 */
object CommandWords {
    enum class Cmd { Back, Home, Down, Up, ShowNumbers, HideNumbers, Cancel }

    /** Phrases per command. A command matches when one phrase appears as whole words. */
    private val PHRASES: Map<Cmd, List<String>> = mapOf(
        Cmd.Back to listOf(
            // Gujarati
            "પાછળ જાઓ", "પાછા જાઓ", "પાછું જાઓ", "પાછળ જા", "પાછા જા", "pachhal jao", "pacha jao", "pachu jao",
            // Marathi
            "मागे जा", "परत जा", "मागे जा ना", "mage ja", "maage ja", "parat ja",
            // Bengali
            "পিছনে যাও", "ফিরে যাও", "পেছনে যাও", "pichone jao", "phire jao",
            // Tamil
            "பின்னால் போ", "பின்னாடி போ", "பின் செல்", "திரும்பி போ", "pinnadi po", "pinnal po",
            // Telugu
            "వెనక్కి వెళ్ళు", "వెనక్కి వెళ్లు", "వెనక్కి", "venakki vellu", "venakki",
            // Kannada
            "ಹಿಂದೆ ಹೋಗು", "ಹಿಂದಕ್ಕೆ ಹೋಗು", "hinde hogu",
            // Malayalam
            "പിന്നോട്ട് പോകൂ", "പിന്നോട്ട് പോ", "തിരികെ പോകൂ", "pinnottu po", "thirike po",
            // Punjabi
            "ਪਿੱਛੇ ਜਾਓ", "ਵਾਪਸ ਜਾਓ", "ਪਿੱਛੇ ਜਾ",
            // Urdu
            "پیچھے جاؤ", "واپس جاؤ", "پیچھے جائیں",
        ),
        Cmd.Home to listOf(
            "હોમ", "ઘરે જાઓ", "होम", "হোম", "ஹோம்", "முகப்பு", "హోమ్", "ಹೋಮ್", "ഹോം", "ਹੋਮ", "ہوم",
        ),
        Cmd.Down to listOf(
            "નીચે કરો", "નીચે જાઓ", "નીચે સ્ક્રોલ", "સ્ક્રોલ ડાઉન", "niche karo",
            "खाली करा", "खाली जा", "खाली स्क्रोल", "khali kara", "khali ja",
            "নিচে যাও", "নিচে করো", "নিচে স্ক্রল", "niche jao",
            "கீழே போ", "கீழே ஸ்க்ரோல்", "கீழே தள்ளு", "keezhe po",
            "కిందకి", "కిందికి స్క్రోల్", "kindaki",
            "ಕೆಳಗೆ ಹೋಗು", "ಕೆಳಗೆ ಸ್ಕ್ರಾಲ್", "kelage",
            "താഴേക്ക്", "താഴോട്ട്", "thazhekku",
            "ਥੱਲੇ ਕਰੋ", "ਹੇਠਾਂ ਜਾਓ", "ਥੱਲੇ ਜਾਓ",
            "نیچے کرو", "نیچے جاؤ",
        ),
        Cmd.Up to listOf(
            "ઉપર કરો", "ઉપર જાઓ", "ઉપર સ્ક્રોલ", "સ્ક્રોલ અપ", "upar karo",
            "वर करा", "वर जा", "वर स्क्रोल", "var kara",
            "উপরে যাও", "উপরে করো", "উপরে স্ক্রল", "upore jao",
            "மேலே போ", "மேலே ஸ்க்ரோல்", "mele po",
            "పైకి", "పైకి స్క్రోల్", "paiki",
            "ಮೇಲೆ ಹೋಗು", "ಮೇಲೆ ಸ್ಕ್ರಾಲ್",
            "മുകളിലേക്ക്", "mukalilekku",
            "ਉੱਪਰ ਕਰੋ", "ਉੱਪਰ ਜਾਓ",
            "اوپر کرو", "اوپر جاؤ",
        ),
        Cmd.HideNumbers to listOf(
            "નંબર છુપાવો", "નંબર હટાવો", "નંબર બંધ કરો", "number chhupavo", "number hatavo",
            "नंबर लपवा", "नंबर बंद करा", "क्रमांक लपवा", "number lapva",
            "নম্বর লুকাও", "নম্বর বন্ধ করো", "নম্বর সরাও",
            "எண்களை மறை", "நம்பர் மறை", "நம்பர்களை மறை",
            "నంబర్లు దాచు", "నంబర్లు తీసేయి", "సంఖ్యలు దాచు",
            "ನಂಬರ್ ಮರೆಮಾಡು", "ಸಂಖ್ಯೆ ಮರೆಮಾಡು", "ನಂಬರ್ ತೆಗೆ",
            "നമ്പർ മറയ്ക്കൂ", "നമ്പറുകൾ മറയ്ക്കൂ",
            "ਨੰਬਰ ਲੁਕਾਓ", "ਨੰਬਰ ਹਟਾਓ", "ਨੰਬਰ ਬੰਦ ਕਰੋ",
            "نمبر چھپاؤ", "نمبر ہٹاؤ", "نمبر بند کرو",
        ),
        Cmd.ShowNumbers to listOf(
            "નંબર બતાવો", "નંબર દેખાડો", "number batavo",
            "नंबर दाखवा", "क्रमांक दाखवा", "number dakhva",
            "নম্বর দেখাও", "সংখ্যা দেখাও", "number dekhao",
            "எண்களை காட்டு", "நம்பர் காட்டு", "நம்பர்களை காட்டு",
            "నంబర్లు చూపించు", "సంఖ్యలు చూపించు", "నంబర్లు చూపు",
            "ನಂಬರ್ ತೋರಿಸು", "ಸಂಖ್ಯೆ ತೋರಿಸು",
            "നമ്പർ കാണിക്കൂ", "നമ്പറുകൾ കാണിക്കൂ",
            "ਨੰਬਰ ਦਿਖਾਓ",
            "نمبر دکھاؤ", "نمبر دکھائیں",
        ),
        Cmd.Cancel to listOf(
            "રદ કરો", "બંધ કરો", "રહેવા દો", "rehva do",
            "रद्द करा", "थांबा", "राहू दे", "थांब",
            "বাতিল করো", "থামো", "বাতিল",
            "ரத்து செய்", "நிறுத்து", "ரத்து",
            "రద్దు చేయి", "ఆపు", "రద్దు",
            "ರದ್ದು ಮಾಡು", "ನಿಲ್ಲಿಸು", "ರದ್ದು",
            "റദ്ദാക്കൂ", "നിർത്തൂ",
            "ਰੱਦ ਕਰੋ", "ਰੁਕੋ",
            "منسوخ کرو", "رکو", "منسوخ",
        ),
    )

    /** "Press / tap" in each language; with a number it means "tap that number". */
    private val PRESS = listOf(
        "દબાવો", "દબાવ", "ટેપ કરો", "dabavo", "दाबा", "दाब", "চাপো", "টিপো", "চাপুন", "அழுத்து", "அழுத்தவும்",
        "నొక్కు", "నొక్కండి", "ಒತ್ತು", "ಒತ್ತಿ", "അമർത്തൂ", "അമർത്തുക", "ਦਬਾਓ", "دباؤ", "دبائیں",
        "નંબર", "नंबर", "क्रमांक", "নম্বর", "நம்பர்", "எண்", "నంబర్", "ನಂಬರ್", "നമ്പർ", "ਨੰਬਰ", "نمبر",
    )

    /** Numbers 1-20 in each language's words. */
    val NUMBERS: Map<String, Int> = buildMap {
        fun add(vararg words: String) = words.forEachIndexed { i, w -> put(w, i + 1) }
        add("એક", "બે", "ત્રણ", "ચાર", "પાંચ", "છ", "સાત", "આઠ", "નવ", "દસ", "અગિયાર", "બાર", "તેર", "ચૌદ", "પંદર", "સોળ", "સત્તર", "અઢાર", "ઓગણીસ", "વીસ")
        add("एक", "दोन", "तीन", "चार", "पाच", "सहा", "सात", "आठ", "नऊ", "दहा", "अकरा", "बारा", "तेरा", "चौदा", "पंधरा", "सोळा", "सतरा", "अठरा", "एकोणीस", "वीस")
        add("এক", "দুই", "তিন", "চার", "পাঁচ", "ছয়", "সাত", "আট", "নয়", "দশ", "এগারো", "বারো", "তেরো", "চোদ্দ", "পনেরো", "ষোলো", "সতেরো", "আঠারো", "উনিশ", "কুড়ি")
        add("ஒன்று", "இரண்டு", "மூன்று", "நான்கு", "ஐந்து", "ஆறு", "ஏழு", "எட்டு", "ஒன்பது", "பத்து", "பதினொன்று", "பன்னிரண்டு", "பதிமூன்று", "பதினான்கு", "பதினைந்து", "பதினாறு", "பதினேழு", "பதினெட்டு", "பத்தொன்பது", "இருபது")
        add("ఒకటి", "రెండు", "మూడు", "నాలుగు", "ఐదు", "ఆరు", "ఏడు", "ఎనిమిది", "తొమ్మిది", "పది", "పదకొండు", "పన్నెండు", "పదమూడు", "పద్నాలుగు", "పదిహేను", "పదహారు", "పదిహేడు", "పద్దెనిమిది", "పందొమ్మిది", "ఇరవై")
        add("ಒಂದು", "ಎರಡು", "ಮೂರು", "ನಾಲ್ಕು", "ಐದು", "ಆರು", "ಏಳು", "ಎಂಟು", "ಒಂಬತ್ತು", "ಹತ್ತು", "ಹನ್ನೊಂದು", "ಹನ್ನೆರಡು", "ಹದಿಮೂರು", "ಹದಿನಾಲ್ಕು", "ಹದಿನೈದು", "ಹದಿನಾರು", "ಹದಿನೇಳು", "ಹದಿನೆಂಟು", "ಹತ್ತೊಂಬತ್ತು", "ಇಪ್ಪತ್ತು")
        add("ഒന്ന്", "രണ്ട്", "മൂന്ന്", "നാല്", "അഞ്ച്", "ആറ്", "ഏഴ്", "എട്ട്", "ഒമ്പത്", "പത്ത്", "പതിനൊന്ന്", "പന്ത്രണ്ട്", "പതിമൂന്ന്", "പതിനാല്", "പതിനഞ്ച്", "പതിനാറ്", "പതിനേഴ്", "പതിനെട്ട്", "പത്തൊമ്പത്", "ഇരുപത്")
        add("ਇੱਕ", "ਦੋ", "ਤਿੰਨ", "ਚਾਰ", "ਪੰਜ", "ਛੇ", "ਸੱਤ", "ਅੱਠ", "ਨੌਂ", "ਦਸ", "ਗਿਆਰਾਂ", "ਬਾਰਾਂ", "ਤੇਰਾਂ", "ਚੌਦਾਂ", "ਪੰਦਰਾਂ", "ਸੋਲਾਂ", "ਸਤਾਰਾਂ", "ਅਠਾਰਾਂ", "ਉੱਨੀ", "ਵੀਹ")
        add("ایک", "دو", "تین", "چار", "پانچ", "چھ", "سات", "آٹھ", "نو", "دس", "گیارہ", "بارہ", "تیرہ", "چودہ", "پندرہ", "سولہ", "سترہ", "اٹھارہ", "انیس", "بیس")
        put("ਨੌ", 9)
        put("ছয়", 6)
        put("নয়", 9)
    }

    /** Every script's digits (Gujarati ૩, Bengali ৩, Arabic ٣ …) → 0-9. */
    fun latinDigits(text: String): String = buildString(text.length) {
        for (c in text) {
            val zero = DIGIT_ZEROS.firstOrNull { c in it..(it + 9) }
            append(if (zero != null) '0' + (c - zero) else c)
        }
    }

    fun match(raw: String): LocalCommand? {
        val s = " " + clean(raw) + " "
        if (s.isBlank()) return null
        tap(s)?.let { return it }
        for (cmd in ORDER) {
            if (PHRASES.getValue(cmd).any { " ${clean(it)} " in s }) return toCommand(cmd)
        }
        return null
    }

    /** "ત્રણ", "ત્રણ દબાવો", "નંબર ૩", "3 दाबा": a number alone or with a press word. */
    private fun tap(s: String): LocalCommand? {
        val words = s.trim().split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 3) return null
        val numbers = words.mapNotNull { it.toIntOrNull() ?: NUMBERS[it] }
        val rest = words.filter { it.toIntOrNull() == null && it !in NUMBERS }
        if (numbers.size != 1 || rest.any { r -> PRESS.none { clean(it) == r } }) return null
        val n = numbers.single()
        return if (n in 1..NavRouter.MAX_NUMBER) LocalCommand.TapNumber(n) else null
    }

    private fun toCommand(cmd: Cmd): LocalCommand = when (cmd) {
        Cmd.Back -> LocalCommand.Back
        Cmd.Home -> LocalCommand.Home
        Cmd.Down -> LocalCommand.Scroll(down = true)
        Cmd.Up -> LocalCommand.Scroll(down = false)
        Cmd.ShowNumbers -> LocalCommand.ShowNumbers
        Cmd.HideNumbers -> LocalCommand.HideNumbers
        Cmd.Cancel -> LocalCommand.Stop
    }

    private fun clean(text: String) = latinDigits(text).lowercase()
        .replace(Regex("[।॥,.?!؟،\"'()]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    /** Hide before show (both say "number"); cancel last (its words are short). */
    private val ORDER = listOf(Cmd.HideNumbers, Cmd.ShowNumbers, Cmd.Back, Cmd.Home, Cmd.Down, Cmd.Up, Cmd.Cancel)

    private val DIGIT_ZEROS = listOf('०', '૦', '০', '੦', '௦', '౦', '೦', '൦', '٠', '۰', '୦')

    /**
     * The recogniser locale for the reply-language setting: Indian languages as xx-IN; Auto and
     * Hinglish as Hindi (India), which also writes English words, so both kinds of command work.
     */
    fun speechLocale(setting: String): String = when (setting) {
        "auto", "hinglish", "hi" -> "hi-IN"
        "en" -> "en-IN"
        in INDIAN -> "$setting-IN"
        else -> setting
    }

    private val INDIAN = setOf("gu", "mr", "bn", "ta", "te", "kn", "ml", "pa", "ur", "or", "as")
}
