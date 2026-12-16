package app.shilex.android.local

import app.shilex.android.local.LocalCommand.Back
import app.shilex.android.local.LocalCommand.HandsFreeOff
import app.shilex.android.local.LocalCommand.HideNumbers
import app.shilex.android.local.LocalCommand.Home
import app.shilex.android.local.LocalCommand.PlayVideo
import app.shilex.android.local.LocalCommand.Scroll
import app.shilex.android.local.LocalCommand.ShowGrid
import app.shilex.android.local.LocalCommand.ShowNumbers
import app.shilex.android.local.LocalCommand.Stop
import app.shilex.android.local.LocalCommand.TapNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice navigation phrases, including exactly what the test phone's recogniser wrote. */
class NavRouterTest {
    private fun check(expected: LocalCommand?, vararg phrases: String) =
        phrases.forEach { assertEquals(it, expected, LocalRouter.match(it)) }

    @Test
    fun backInEveryLanguage() = check(
        Back,
        "go back", "Back", "पीछे जाओ", "Piche jao", "peeche jao", "wapas jao", "वापस जाओ", "Rika, go back.", "Hey Rika, go back.",
        "પાછળ જાઓ", "pachhal jao", "मागे जा", "পিছনে যাও", "பின்னால் போ", "వెనక్కి వెళ్ళు", "ಹಿಂದೆ ಹೋಗು",
        "പിന്നോട്ട് പോകൂ", "ਪਿੱਛੇ ਜਾਓ", "پیچھے جاؤ",
    )

    @Test
    fun scrollingInEveryLanguage() {
        check(Scroll(down = true), "scroll down", "niche karo", "नीचे करो", "neeche jao", "નીચે કરો", "खाली करा", "নিচে যাও", "கீழே போ", "కిందకి", "ಕೆಳಗೆ ಹೋಗು", "താഴേക്ക്", "ਥੱਲੇ ਕਰੋ", "نیچے کرو")
        check(Scroll(down = false), "scroll up", "upar karo", "ऊपर करो", "open karo", "upper karo", "ઉપર કરો", "वर करा", "উপরে যাও", "மேலே போ", "పైకి", "ಮೇಲೆ ಹೋಗು", "മുകളിലേക്ക്", "ਉੱਪਰ ਕਰੋ", "اوپر کرو")
    }

    @Test
    fun homeNumbersGridCancel() {
        check(Home, "go home", "home screen", "होम", "હોમ")
        check(ShowNumbers, "show numbers", "नंबर दिखाओ", "number dikhao", "નંબર બતાવો", "नंबर दाखवा", "নম্বর দেখাও", "நம்பர் காட்டு", "నంబర్లు చూపించు", "ನಂಬರ್ ತೋರಿಸು", "നമ്പർ കാണിക്കൂ", "ਨੰਬਰ ਦਿਖਾਓ", "نمبر دکھاؤ")
        check(HideNumbers, "hide numbers", "नंबर हटाओ", "number band karo", "નંબર છુપાવો", "नंबर लपवा", "নম্বর লুকাও", "ਨੰਬਰ ਹਟਾਓ")
        check(ShowGrid, "show grid", "grid dikhao")
        check(Stop, "cancel", "रद કરો".replace("रद", "રદ"), "रद्द करा", "বাতিল করো", "ரத்து", "ఆపు", "ਰੁਕੋ")
        check(HandsFreeOff, "hands-free off", "hands free band karo")
    }

    @Test
    fun numbersInEveryLanguage() {
        check(TapNumber(3), "three", "3", "tap 3", "tap three", "तीन", "तीन दबाओ", "teen dabao", "number 3", "३ दबाओ",
            "ત્રણ", "ત્રણ દબાવો", "નંબર ૩", "तीन दाबा", "তিন", "மூன்று", "మూడు", "ಮೂರು", "മൂന്ന്", "ਤਿੰਨ", "تین")
        check(TapNumber(2), "do dabao", "tap do", "दो दबाओ", "બે", "दोन")
        check(TapNumber(12), "tap twelve", "12", "बारह", "બાર")
        // "do" alone is "give", not 2.
        assertNotEquals(TapNumber(2), LocalRouter.match("do"))
    }

    @Test
    fun unclearNumbersAreAskedAgain() {
        assertTrue(LocalRouter.unsureNumber(listOf("3", "13")))
        assertFalse(LocalRouter.unsureNumber(listOf("3", "three", "tree")))
    }

    @Test
    fun youtube() {
        check(PlayVideo(""), "open YouTube and play a video", "YouTube kholo aur video chalao", "play a video on YouTube")
        check(PlayVideo("kesariya"), "YouTube pe kesariya chalao", "play kesariya on youtube")
    }

    @Test
    fun skipAd() {
        check(
            LocalCommand.SkipAd,
            "skip ad", "Skip ads", "skip the ad", "Rika, skip ad.", "Hey Rika, skip ad.", "please skip the ads", "ad skip karo", "add skip kar do",
            "skip", "skip karo", "skip it", "ad hatao", "vigyapan hatao", "स्किप करो", "ऐड स्किप करो", "विज्ञापन हटाओ",
            "skip advertisement",
            // How the test phone's recogniser wrote it.
            "skip at", "skip 8", "skip ahead", "skipad", "skip a", "skip and",
        )
        assertEquals(LocalCommand.SkipAd, LocalRouter.match(listOf("skip at", "skip it")))
        assertNotEquals(LocalCommand.SkipAd, LocalRouter.match("next song"))
    }

    @Test
    fun videosWithoutSayingYouTube() {
        check(PlayVideo("sourav joshi vlog"), "play Sourav Joshi vlog", "Sourav Joshi ka vlog chalao", "Sourav Joshi vlog dikhao")
        check(PlayVideo("sourav joshi blog"), "play Sourav Joshi blog")
        check(PlayVideo("pushpa 2 trailer"), "play the Pushpa 2 trailer", "Pushpa 2 ka trailer dikhao")
        // Songs stay with the music app; tickets with booking; questions go to Gemini.
        listOf("play kesariya song", "Arijit ka gaana chalao", "Pushpa movie ki tickets dikhao", "what is a vlog")
            .forEach { assertFalse(it, LocalRouter.match(it) is PlayVideo) }
    }

    @Test
    fun oldCommandsStillWork() {
        check(LocalCommand.Media(MediaKey.Previous), "previous song", "pichla gaana")
        check(LocalCommand.OpenApp("youtube"), "open YouTube")
    }

    @Test
    fun recogniserLanguage() {
        assertEquals("hi-IN", CommandWords.speechLocale("auto"))
        assertEquals("gu-IN", CommandWords.speechLocale("gu"))
        assertEquals("en-IN", CommandWords.speechLocale("en"))
        assertEquals("hi-IN" to true, SpeechFallback.choose("hi-IN", "network", emptySet()))
        assertEquals("en-IN" to true, SpeechFallback.choose("hi-IN", "network", setOf("hi-IN" to true)))
        assertEquals("hi-IN" to false, SpeechFallback.choose("hi-IN", "network", setOf("hi-IN" to true, "en-IN" to true)))
        // Without permission for the online service, nothing online is ever chosen.
        assertEquals("en-IN" to true, SpeechFallback.choose("hi-IN", "offline", setOf("hi-IN" to true, "en-IN" to true)))
    }
}

class NavRouterSoundsTest {
    @Test
    fun recogniserSpellingsOfTap() {
        assertEquals(LocalCommand.TapNumber(3), LocalRouter.match("death three Rika"))
        assertEquals(LocalCommand.TapNumber(3), LocalRouter.match("death 3 Rika"))
        assertEquals(LocalCommand.TapNumber(4), LocalRouter.match("tab 4"))
        assertEquals(LocalCommand.TapNumber(3), LocalRouter.match("number 3"))
    }

    @Test
    fun wakeActivatedAndSleepCommandsRouteLocally() {
        assertEquals(LocalCommand.Time, LocalRouter.match("Rika, what time is it?"))
        assertEquals(LocalCommand.Torch(true), LocalRouter.match("Hey Rika, turn on the flashlight."))
        assertEquals(LocalCommand.OpenApp("settings"), LocalRouter.match("Rika, open settings."))
        assertEquals(LocalCommand.StopListening, LocalRouter.match("Rika sleep"))
        assertEquals(LocalCommand.StopListening, LocalRouter.match("Rika stop listening"))
        assertEquals(LocalCommand.TurnOff, LocalRouter.match("Rika off"))
    }
}
