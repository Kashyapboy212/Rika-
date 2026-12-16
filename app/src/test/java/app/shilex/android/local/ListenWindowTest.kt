package app.shilex.android.local

import app.shilex.android.local.ListenWindow.Next
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenWindowTest {
    private var now = 0L
    private var limit = 20_000L
    private fun window() = ListenWindow({ limit }, { now })

    @Test
    fun speakingAtSecond19IsNotCutOffAndTheNextCommandGetsAFreshInterval() {
        val w = window()
        w.ready(fresh = true)
        now = 19_000
        w.speechStarted() // the interval pauses here
        now = 26_000 // a long command and a slow reply
        w.heard()
        w.ready(fresh = true) // listening reopens after the reply
        assertEquals(20_000L, w.remainingMs())
    }

    @Test
    fun theEngineEndingARequestKeepsTheSameInterval() {
        val w = window()
        w.ready(fresh = true)
        now = 8_000 // the recogniser gave up on silence by itself
        assertEquals(Next.Rearm(ListenWindow.REARM_MS), w.nothingHeard())
        w.ready(fresh = false)
        assertEquals(12_000L, w.remainingMs())
        now = 20_000
        assertEquals(Next.Expire, w.nothingHeard())
    }

    @Test
    fun anUnclearUtteranceGetsAFreshTry() {
        val w = window()
        w.ready(fresh = true)
        now = 19_500
        w.speechStarted()
        now = 21_000
        assertEquals(Next.Rearm(ListenWindow.REARM_MS), w.nothingHeard())
        w.ready(fresh = false)
        assertEquals(20_000L, w.remainingMs())
    }

    @Test
    fun neverMeansNoDeadline() {
        limit = 0
        val w = window()
        w.ready(fresh = true)
        now = 10 * 60_000L
        assertNull(w.remainingMs())
        assertTrue(w.nothingHeard() is Next.Rearm)
    }

    @Test
    fun failuresBackOffThenGiveUp() {
        limit = 0
        val w = window()
        w.ready(fresh = true)
        assertEquals(Next.Rearm(1_000), w.failed())
        assertEquals(Next.Rearm(2_000), w.failed())
        assertEquals(Next.Rearm(4_000), w.failed())
        assertEquals(Next.Rearm(8_000), w.failed())
        assertEquals(Next.GiveUp, w.failed())
        w.heard()
        assertEquals(Next.Rearm(1_000), w.failed())
    }

    @Test
    fun yesAndNo() {
        listOf("yes", "Haan", "हाँ", "haan ji", "okay", "turn it on", "kar do").forEach { assertTrue(it, YesNo.yes(it)) }
        listOf("no", "nahi", "नहीं", "rehne do").forEach { assertTrue(it, YesNo.no(it)) }
        assertFalse(YesNo.yes("go back"))
    }

    @Test
    fun endingTheSessionByVoice() {
        listOf(
            "OK Rika, bandh ho jao", "Rika band ho jao", "Rika band karo", "Turn off Rika", "Rika off",
            "रीका बंद करो", "रीका बंद हो जाओ", "Hey Rika band karo",
        ).forEach { assertTrue(it, NavRouter.turnOff(it)) }
        // Old wake name no longer turns off or addresses the assistant.
        listOf("Jarvis off", "Turn off Jarvis", "Jarvis band karo", "Hey Jarvis band karo")
            .forEach { assertFalse(it, NavRouter.turnOff(it)) }
        // Dictated or longer sentences don't end it.
        listOf("type Rika band karo", "message mummy saying rika band karo", "rika band karo aur volume badhao")
            .forEach { assertFalse(it, NavRouter.turnOff(it)) }
        assertEquals(LocalCommand.TurnOff, LocalRouter.match("Rika band karo"))
        // Gemini's running transcript carries earlier room talk before the phrase.
        assertTrue(NavRouter.endsWithTurnOff("itna utaar kari pada pahla Rika band karo"))
        assertFalse(NavRouter.endsWithTurnOff("rika band karo aur volume badhao"))
        // "Microphone off" stays the separate, stronger command.
        assertEquals(LocalCommand.HandsFreeOff, LocalRouter.match("mic poora band karo"))
        // Sleep and stop listening commands return to standby.
        assertEquals(LocalCommand.StopListening, LocalRouter.match("Rika sleep"))
        assertEquals(LocalCommand.StopListening, LocalRouter.match("Hey Rika go to sleep"))
        assertEquals(LocalCommand.StopListening, LocalRouter.match("Rika stop listening"))
        assertEquals(LocalCommand.TurnOff, LocalRouter.match("Rika off"))
    }

    @Test
    fun defaultActivationWindowExpiresAndFollowUpIgnoresBackgroundChatter() {
        limit = ListenWindow.DEFAULT_SECONDS * 1_000L
        assertEquals(8_000L, limit)
        val w = window()
        w.ready(fresh = true)
        assertEquals(8_000L, w.remainingMs())
        now = 8_000L
        assertEquals(Next.Expire, w.nothingHeard())

        // After answering a command, follow-up window shrinks to 5s and ignores background speech.
        w.heard()
        w.ready(fresh = true, overrideLimitMs = ListenWindow.FOLLOW_UP_SECONDS * 1_000L)
        assertEquals(5_000L, w.remainingMs())
        now = 2_000L + 8_000L // t=10_000 -> 2s elapsed since t=8_000
        w.speechStarted()
        // Background room speech must not reset or extend the 5s follow-up countdown.
        assertEquals(Next.Rearm(ListenWindow.REARM_MS), w.ignoredSpeech())
        now = 13_000L // 5s after t=8_000
        w.speechStarted()
        assertEquals(Next.Expire, w.ignoredSpeech())
    }
}
