package app.shilex.android.local

import app.shilex.android.local.SkippedSteps.Used
import org.junit.Assert.assertEquals
import org.junit.Test

class SkippedStepsTest {
    @Test
    fun aDroppedFlashlightStepIsFound() {
        // Seen on the test phone: Gemini only told the time.
        assertEquals(
            listOf(LocalCommand.Torch(on = false)),
            SkippedSteps.find("Torch off, then what time is it", listOf(Used("get_current_datetime", ""))),
        )
    }

    @Test
    fun nothingIsRedoneWhenGeminiTouchedThatSetting() {
        assertEquals(emptyList<LocalCommand>(), SkippedSteps.find("torch off and tell me a joke", listOf(Used("device_control", "torch_off"))))
        // Even if Gemini picked differently, the phone doesn't overrule it.
        assertEquals(emptyList<LocalCommand>(), SkippedSteps.find("volume 40 percent and tell me a joke", listOf(Used("device_control", "volume_up"))))
        assertEquals(emptyList<LocalCommand>(), SkippedSteps.find("pause and what time is it", listOf(Used("media_control", "pause"))))
    }

    @Test
    fun onlyWhenSeveralThingsWereAsked() {
        assertEquals(emptyList<LocalCommand>(), SkippedSteps.find("torch off", emptyList()))
        assertEquals(emptyList<LocalCommand>(), SkippedSteps.find("", emptyList()))
    }

    @Test
    fun onlySimplePhoneSettings() {
        // Opening apps, videos, navigation and questions are never redone by the safety net.
        assertEquals(emptyList<LocalCommand>(), SkippedSteps.find("open YouTube and go back", emptyList()))
        assertEquals(emptyList<LocalCommand>(), SkippedSteps.find("what time is it and battery", emptyList()))
    }

    @Test
    fun severalMissedStepsAreAllFound() {
        assertEquals(
            listOf(LocalCommand.Torch(on = true), LocalCommand.SetVolume(30)),
            SkippedSteps.find("torch on, volume 30 percent and tell me a joke", emptyList()),
        )
    }

    @Test
    fun theNoteSaysWhatWasDone() {
        assertEquals("turned the flashlight off", SkippedSteps.describe(LocalCommand.Torch(false)))
        assertEquals("set the volume to 30 percent", SkippedSteps.describe(LocalCommand.SetVolume(30)))
    }
}
