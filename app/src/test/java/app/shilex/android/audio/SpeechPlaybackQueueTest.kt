package app.shilex.android.audio

import app.shilex.android.audio.SpeechPlaybackQueue.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechPlaybackQueueTest {
    private fun chunk(index: Int, part: Int = 0) =
        SpeechChunk("Chunk $index text.", SpokenLanguage.ENGLISH, partIndex = part)

    @Test
    fun waitsForEngineReadyThenPlaysFullMultiChunkReplyInOrder() {
        val queue = SpeechPlaybackQueue()
        val chunks = listOf(chunk(0, part = 0), chunk(1, part = 0), chunk(2, part = 1))
        val (sessionId, queued) = queue.start(Kind.Reply, chunks)
        assertNull(queued.next)
        assertTrue(queue.isActive)

        var step = queue.onEngineReady()
        assertEquals("$sessionId:0:0", step.next?.id)

        step = queue.onDone("$sessionId:0:0")
        assertNull(step.completedPart)
        assertEquals("$sessionId:1:0", step.next?.id)

        step = queue.onDone("$sessionId:1:0")
        assertEquals(sessionId to 0, step.completedPart)
        assertEquals("$sessionId:2:0", step.next?.id)

        step = queue.onDone("$sessionId:2:0")
        assertEquals(sessionId to 1, step.completedPart)
        assertNotNull(step.completed)
        assertTrue(step.completed!!.allSucceeded)
        assertFalse(step.completed!!.interrupted)
        assertFalse(queue.isActive)
    }

    @Test
    fun ignoresStaleCallbacksFromSupersededSessions() {
        val queue = SpeechPlaybackQueue()
        queue.onEngineReady()
        val (firstId, firstStep) = queue.start(Kind.Reply, listOf(chunk(0), chunk(1)))
        val (secondId, secondStep) = queue.start(Kind.Reply, listOf(chunk(0), chunk(1)))
        assertTrue(secondStep.stopEngine)
        assertEquals(firstId, secondStep.completed?.sessionId)
        assertTrue(secondStep.completed!!.interrupted)

        // Late onDone and onError from session 1 must never advance or end session 2.
        val staleDone = queue.onDone(firstStep.next?.id)
        val staleError = queue.onError(firstStep.next?.id)
        assertNull(staleDone.next)
        assertNull(staleDone.completed)
        assertNull(staleError.next)
        assertNull(staleError.completed)
        assertEquals(secondId, queue.currentSessionId())
    }

    @Test
    fun retriesOnlyTheFailedChunkWithLocaleFallbackWithoutReplayingEarlierChunks() {
        val queue = SpeechPlaybackQueue(maxRetriesPerChunk = 2)
        queue.onEngineReady()
        val (id, s0) = queue.start(Kind.Reply, listOf(chunk(0), chunk(1), chunk(2)))
        val s1 = queue.onDone(s0.next!!.id)
        assertEquals(1, s1.next!!.chunkIndex)

        // First retry on chunk 1.
        val retry1 = queue.onError(s1.next!!.id)
        assertEquals(1, retry1.next!!.chunkIndex)
        assertEquals(1, retry1.next!!.attempt)
        assertFalse(retry1.next!!.useFallbackLocale)
        assertTrue(retry1.next!!.delayMs > 0L)

        // Second retry on chunk 1 engages fallback locale.
        val retry2 = queue.onError(retry1.next!!.id)
        assertEquals(1, retry2.next!!.chunkIndex)
        assertEquals(2, retry2.next!!.attempt)
        assertTrue(retry2.next!!.useFallbackLocale)

        // Recovery proceeds straight to chunk 2 without repeating chunk 0.
        val s2 = queue.onDone(retry2.next!!.id)
        assertEquals("$id:2:0", s2.next!!.id)
        val done = queue.onDone(s2.next!!.id)
        assertTrue(done.completed!!.allSucceeded)
    }

    @Test
    fun advancesSafelyWhenChunkRetriesAreExhaustedAndSkipsFailedPartDelivery() {
        val queue = SpeechPlaybackQueue(maxRetriesPerChunk = 1)
        queue.onEngineReady()
        val (id, s0) = queue.start(Kind.Reply, listOf(chunk(0, part = 0), chunk(1, part = 1)))
        val retry = queue.onError(s0.next!!.id)
        val skipped = queue.onError(retry.next!!.id)
        assertNull(skipped.completedPart)
        assertEquals("$id:1:0", skipped.next!!.id)

        val finished = queue.onDone(skipped.next!!.id)
        assertEquals(id to 1, finished.completedPart)
        assertFalse(finished.completed!!.allSucceeded)
        assertFalse(queue.isActive)
    }

    @Test
    fun queuesNoticesBehindActiveReplyAndDefersShutdownUntilComplete() {
        val queue = SpeechPlaybackQueue()
        queue.onEngineReady()
        val (replyId, replyStep) = queue.start(Kind.Reply, listOf(chunk(0)))
        val (noticeId, noticeStep) = queue.start(Kind.Notice, listOf(chunk(9)))
        assertFalse(noticeStep.stopEngine)
        assertNull(noticeStep.next)
        assertEquals(replyId, queue.currentSessionId())

        val afterReply = queue.onDone(replyStep.next!!.id)
        assertEquals(replyId, afterReply.completed?.sessionId)
        assertEquals("$noticeId:0:0", afterReply.next?.id)

        // Shutdown requested mid-notice waits until the notice finishes playing.
        assertFalse(queue.requestShutdown())
        val afterNotice = queue.onDone(afterReply.next!!.id)
        assertEquals(noticeId, afterNotice.completed?.sessionId)
        assertTrue(afterNotice.shutdownNow)
        assertFalse(queue.isActive)
    }

    @Test
    fun repeatedConversationsRunCleanlyAfterVoiceSwitching() {
        val queue = SpeechPlaybackQueue()
        queue.onEngineReady()
        repeat(5) { round ->
            val (id, start) = queue.start(if (round % 2 == 0) Kind.Preview else Kind.Reply, listOf(chunk(round)))
            assertNotNull(start.next)
            val end = queue.onDone(start.next!!.id)
            assertEquals(id, end.completed?.sessionId)
            assertTrue(end.completed!!.allSucceeded)
        }
        assertTrue(queue.requestShutdown())
    }

    @Test
    fun retriesInterruptedChunkInsteadOfAbortingOnUnexpectedEngineStop() {
        val queue = SpeechPlaybackQueue(maxRetriesPerChunk = 2)
        queue.onEngineReady()
        val (id, s0) = queue.start(Kind.Reply, listOf(chunk(0), chunk(1), chunk(2)))
        val s1 = queue.onDone(s0.next!!.id)
        assertEquals(1, s1.next!!.chunkIndex)

        // External TTS interruption while switching apps must retry chunk 1, never drop chunk 2.
        val recovered = queue.onStopped(s1.next!!.id, interrupted = true)
        assertNull(recovered.completed)
        assertNotNull(recovered.next)
        assertEquals(1, recovered.next!!.chunkIndex)
        assertEquals(1, recovered.next!!.attempt)
        assertTrue(recovered.next!!.delayMs >= SpeechPlaybackQueue.STOP_RETRY_DELAY_MS)
        assertTrue(queue.isActive)

        val s2 = queue.onDone(recovered.next!!.id)
        assertEquals("$id:2:0", s2.next!!.id)
        val finished = queue.onDone(s2.next!!.id)
        assertTrue(finished.completed!!.allSucceeded)
        assertFalse(finished.completed!!.interrupted)
    }

    @Test
    fun pausesAndResumesExactChunkAcrossTransientAudioFocusLossWithoutSpendingRetries() {
        val queue = SpeechPlaybackQueue(maxRetriesPerChunk = 2)
        queue.onEngineReady()
        val (id, s0) = queue.start(Kind.Reply, listOf(chunk(0), chunk(1), chunk(2)))
        val s1 = queue.onDone(s0.next!!.id)
        val originalId = s1.next!!.id

        val paused = queue.onFocusPaused()
        assertTrue(paused.stopEngine)
        assertTrue(queue.isPausedForFocus)
        assertTrue(queue.isActive)

        // Stale onStop triggered by our pause call is ignored while paused.
        val ignoredStop = queue.onStopped(originalId, interrupted = true)
        assertNull(ignoredStop.next)
        assertNull(ignoredStop.completed)

        val resumed = queue.onFocusResumed()
        assertFalse(queue.isPausedForFocus)
        assertNotNull(resumed.next)
        assertEquals(1, resumed.next!!.chunkIndex)
        assertEquals(0, resumed.next!!.attempt) // retry allowance preserved
        assertEquals(1, resumed.next!!.resumeCount)
        assertEquals("$id:1:0:r1", resumed.next!!.id)

        val s2 = queue.onDone(resumed.next!!.id)
        assertEquals("$id:2:0", s2.next!!.id)
        val done = queue.onDone(s2.next!!.id)
        assertTrue(done.completed!!.allSucceeded)
    }

    @Test
    fun preservesCurrentChunkIndexAcrossTtsEngineRebind() {
        val queue = SpeechPlaybackQueue()
        queue.onEngineReady()
        val (id, s0) = queue.start(Kind.Reply, listOf(chunk(0), chunk(1)))
        val s1 = queue.onDone(s0.next!!.id)
        assertEquals(1, s1.next!!.chunkIndex)

        val reconnecting = queue.onEngineReconnecting()
        assertTrue(reconnecting.stopEngine)
        assertTrue(queue.isActive)

        // Once the new TextToSpeech binder reports SUCCESS, chunk 1 resumes cleanly without repeating chunk 0.
        val readyAgain = queue.onEngineReady()
        assertNotNull(readyAgain.next)
        assertEquals(1, readyAgain.next!!.chunkIndex)
        assertEquals("$id:1:0:r1", readyAgain.next!!.id)
    }
}
