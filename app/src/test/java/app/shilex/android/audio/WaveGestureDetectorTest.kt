package app.shilex.android.audio

import app.shilex.android.audio.WaveGestureDetector.Outcome
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveGestureDetectorTest {

    @Test
    fun rejectsWarmupAndBriefVirtualProximityTouchSpikes() {
        val detector = WaveGestureDetector(warmupMs = 400L, minNearMs = 140L, maxNearMs = 850L)
        detector.reset(nowMs = 1_000L)
        assertTrue(detector.onReading(near = false, nowMs = 1_010L) is Outcome.Ignore)

        // Glitch during initial warmup.
        assertTrue(detector.onReading(near = true, nowMs = 1_200L) is Outcome.Rejected)
        assertTrue(detector.onReading(near = false, nowMs = 1_260L) is Outcome.Ignore)

        // Short 60 ms virtual proximity spike from tapping the screen.
        assertTrue(detector.onReading(near = true, nowMs = 2_000L) is Outcome.Ignore)
        assertTrue(detector.onReading(near = false, nowMs = 2_060L) is Outcome.Rejected)
    }

    @Test
    fun rejectsSustainedCoverLikePocketOrShadeHold() {
        val detector = WaveGestureDetector(warmupMs = 400L, minNearMs = 140L, maxNearMs = 850L)
        detector.reset(nowMs = 0L)
        detector.onReading(near = false, nowMs = 10L)
        detector.onReading(near = true, nowMs = 1_000L)
        assertTrue(detector.onReading(near = false, nowMs = 2_200L) is Outcome.Rejected)
    }

    @Test
    fun confirmsDeliberateHandWavePass() {
        val detector = WaveGestureDetector(warmupMs = 400L, minNearMs = 140L, maxNearMs = 850L)
        detector.reset(nowMs = 0L)
        detector.onReading(near = false, nowMs = 10L)
        assertTrue(detector.onReading(near = true, nowMs = 1_000L) is Outcome.Ignore)
        assertTrue(detector.onReading(near = false, nowMs = 1_320L) is Outcome.Confirmed)
    }

    @Test
    fun ignoresPhoneStartingAlreadyCoveredInPocket() {
        val detector = WaveGestureDetector()
        detector.reset(nowMs = 0L)
        assertTrue(detector.onReading(near = true, nowMs = 500L) is Outcome.Ignore)
        assertTrue(detector.onReading(near = false, nowMs = 800L) is Outcome.Ignore)
    }
}
