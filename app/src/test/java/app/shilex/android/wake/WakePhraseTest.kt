package app.shilex.android.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseTest {
    private fun result(vararg words: Pair<String, Double>) =
        """{"result":[${words.joinToString(",") { """{"word":"${it.first}","conf":${it.second}}""" }}]}"""

    @Test
    fun acceptsRikaAndVariantsAloneOrAfterOpener() {
        assertEquals("Rika", WakePhrase.PHRASE)
        assertTrue(WakePhrase.matches(result("rika" to 0.85), 0.5))
        assertTrue(WakePhrase.matches(result("rica" to 0.85), 0.5))
        assertTrue(WakePhrase.matches(result("ryka" to 0.8), 0.5))
        assertTrue(WakePhrase.matches(result("riker" to 0.78), 0.5))
        assertTrue(WakePhrase.matches(result("ricker" to 0.75), 0.5))
        assertTrue(WakePhrase.matches(result("rikki" to 0.75), 0.5))
        assertTrue(WakePhrase.matches(result("hey" to 1.0, "rika" to 0.9), 0.5))
        assertTrue(WakePhrase.matches(result("ok" to 1.0, "rica" to 0.88), 0.5))
        assertEquals(0.61, WakePhrase.confidence(result("hey" to 0.3, "rica" to 0.61))!!, 1e-9)
        assertTrue(WakePhrase.inPartial("rica"))
        assertTrue(WakePhrase.inPartial("hey rica"))
        assertTrue(WakePhrase.addressed("Rika, what time is it?"))
        assertTrue(WakePhrase.addressed("रीका समय बताओ"))
        assertTrue(WakePhrase.addressed("Rekha, open settings"))
    }

    @Test
    fun rejectsOldJarvisWakeWordCompletely() {
        assertFalse(WakePhrase.matches(result("hey" to 1.0, "jarvis" to 1.0), 0.5))
        assertFalse(WakePhrase.matches(result("jarvis" to 1.0), 0.5))
        assertNull(WakePhrase.confidence(result("hey" to 1.0, "jarvis" to 1.0)))
        assertFalse(WakePhrase.inPartial("jarvis"))
        assertFalse(WakePhrase.inPartial("hey jarvis"))
        assertFalse(WakePhrase.onlyThePhrase("hey Jarvis"))
        assertFalse(WakePhrase.onlyThePhrase("Jarvis"))
        assertFalse(WakePhrase.addressed("Hey Jarvis, what time is it?"))
        val grammar = WakePhrase.grammar().lowercase()
        assertTrue(grammar.contains("\"rica\""))
        assertTrue(grammar.contains("\"[unk]\""))
        assertFalse(grammar.contains("jarvis"))
    }

    @Test
    fun rejectsWeakOrMidSentenceNames() {
        assertFalse(WakePhrase.matches(result("hey" to 1.0, "rica" to 0.3), 0.5))
        assertNull(WakePhrase.confidence(result("[unk]" to 1.0, "rica" to 1.0)))
        assertNull(WakePhrase.confidence("""{"text":""}"""))
    }

    @Test
    fun backoffGrowsAndCaps() {
        assertEquals(2_000L, WakeListener.backoffMs(1))
        assertEquals(60_000L, WakeListener.backoffMs(20))
    }
}

class WakePhraseMusicTest {
    @Test
    fun underAVideoTheNameAloneDoesNotWake() {
        val nameOnly = """{"result":[{"word":"rica","conf":1.0}]}"""
        val full = """{"result":[{"word":"hey","conf":1.0},{"word":"rica","conf":1.0}]}"""
        assertFalse(WakePhrase.matches(nameOnly, 0.5, needOpener = true))
        assertTrue(WakePhrase.matches(full, 0.5, needOpener = true))
        assertTrue(WakePhrase.onlyThePhrase("Rika"))
        assertTrue(WakePhrase.onlyThePhrase("hey Rika"))
        assertTrue(WakePhrase.onlyThePhrase("ok Rica"))
        assertFalse(WakePhrase.onlyThePhrase("Rika go back"))
    }
}
