package app.shilex.android.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextProcessorTest {
    @Test
    fun detectsEnglishHindiAndHinglishAutomatically() {
        assertEquals(SpokenLanguage.ENGLISH, SpeechTextProcessor.detectLanguage("The battery is at 82 percent and charging."))
        assertEquals(SpokenLanguage.HINDI, SpeechTextProcessor.detectLanguage("नमस्ते, अभी शाम के 5 बजे हैं और मौसम बहुत सुहावना है।"))
        assertEquals(SpokenLanguage.HINGLISH, SpeechTextProcessor.detectLanguage("Namaste, aaj ka mausam bahut accha hai."))
        assertEquals(SpokenLanguage.HINGLISH, SpeechTextProcessor.detectLanguage("Kal subah 6 baje ka alarm laga do."))
        assertEquals(SpokenLanguage.HINDI, SpeechTextProcessor.detectLanguage("7:30", preferredSetting = "hi"))
    }

    @Test
    fun normalizesMarkdownNumbersCurrencyAndUnits() {
        val en = SpeechTextProcessor.prepareForSpeech("**RIKA AI**: It's 3:00pm... battery is 85%, ₹1,25,000 saved, temp 28°C on Wi-Fi!", SpokenLanguage.ENGLISH)
        assertFalse(en.contains("**"))
        assertFalse(en.contains("..."))
        assertTrue(en, en.contains("Rika A I"))
        assertTrue(en, en.contains("3 PM"))
        assertTrue(en, en.contains("85 percent"))
        assertTrue(en, en.contains("125000 rupees"))
        assertTrue(en, en.contains("28 degrees Celsius"))
        assertTrue(en, en.contains("Wi Fi"))

        val hi = SpeechTextProcessor.prepareForSpeech("आज तापमान 32°C और बैटरी 80% है, कुल ₹500।", SpokenLanguage.HINDI)
        assertTrue(hi, hi.contains("32 डिग्री सेल्सियस"))
        assertTrue(hi, hi.contains("80 प्रतिशत"))
        assertTrue(hi, hi.contains("500 रुपये"))
    }

    @Test
    fun chunksLongResponsesWithoutTruncatingWordsOrDroppingText() {
        val sentences = (1..14).map { i ->
            "Sentence number $i explains how Rika buffers long spoken answers carefully so nothing stops in the middle of an explanation."
        }
        val full = sentences.joinToString(" ")
        val chunks = SpeechTextProcessor.splitIntoChunks(full, maxChunkChars = 220)
        assertTrue("Expected multiple chunks for long reply", chunks.size >= 6)
        assertTrue(chunks.all { it.text.length <= 220 })
        val rejoined = chunks.joinToString(" ") { it.text }
        assertEquals(full, rejoined)
    }

    @Test
    fun splitsLongHindiAndPreservesMultiPartIndices() {
        val part0 = "पहला संदेश माँ से है। घर आते समय दूध और फल ले आना, आज रात सब साथ खाना खाएँगे।"
        val part1 = "Second message from Rahul. The meeting is moved to 4 PM tomorrow on the main call link."
        val planned = SpeechTextProcessor.planParts(listOf(part0, part1), maxChunkChars = 200)
        assertTrue(planned.any { it.partIndex == 0 && it.language == SpokenLanguage.HINDI })
        assertTrue(planned.any { it.partIndex == 1 && it.language == SpokenLanguage.ENGLISH })
    }

    @Test
    fun mergesTinyAdjacentSentencesToAvoidRoboticPauses() {
        val chunks = SpeechTextProcessor.splitIntoChunks("Done. Torch is on. Anything else?", maxChunkChars = 220)
        assertEquals(1, chunks.size)
        assertEquals("Done. Torch is on. Anything else?", chunks.single().text)
    }
}
