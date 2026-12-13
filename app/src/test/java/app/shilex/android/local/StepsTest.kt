package app.shilex.android.local

import app.shilex.android.local.Steps.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsTest {
    private fun local(text: String): List<LocalCommand> {
        val plan = Steps.plan(text)
        assertTrue("$text → $plan", plan is Plan.Local)
        return (plan as Plan.Local).commands
    }

    @Test
    fun splitsAtJoiningWords() {
        assertEquals(listOf("play sourav joshi vlog", "set volume to 50"), Steps.split("Play Sourav Joshi vlog and set volume to 50"))
        assertEquals(listOf("youtube kholo", "volume kam karo"), Steps.split("YouTube kholo phir volume kam karo"))
        assertEquals(listOf("go back", "scroll down"), Steps.split("go back, then scroll down"))
        assertEquals(listOf("torch on", "battery kitni hai"), Steps.split("torch on aur phir battery kitni hai"))
        assertEquals(listOf("youtube kholo", "volume kam karo"), Steps.split("यूट्यूब खोलो फिर volume kam karo"))
        assertEquals(listOf("what time is it"), Steps.split("Rika, what time is it"))
        assertEquals(listOf("what time is it"), Steps.split("Hey Rika, what time is it"))
    }

    @Test
    fun allLocalPartsRunInOrder() {
        assertEquals(
            listOf(LocalCommand.PlayVideo("sourav joshi vlog"), LocalCommand.SetVolume(50)),
            local("Play Sourav Joshi vlog and set volume to 50"),
        )
        assertEquals(
            listOf(LocalCommand.PlayVideo("sourav joshi vlog"), LocalCommand.SkipAd, LocalCommand.SetVolume(50)),
            local("play Sourav Joshi vlog, skip the ad and set volume to 50"),
        )
        assertEquals(listOf(LocalCommand.Back, LocalCommand.Scroll(down = true)), local("go back then scroll down"))
        assertEquals(listOf(LocalCommand.Torch(on = true), LocalCommand.Battery), local("torch on and battery"))
    }

    @Test
    fun openingYouTubeBeforePlayingIsOneStep() {
        assertEquals(listOf(LocalCommand.PlayVideo("mr beast")), local("open YouTube and play Mr Beast video"))
    }

    @Test
    fun aRequestThePhoneCantDoSendsTheWholeSentenceToGemini() {
        assertEquals(Plan.Mixed, Steps.plan("play Sourav Joshi vlog and send a WhatsApp to mummy"))
        assertEquals(Plan.Mixed, Steps.plan("set volume to 50 and tell me a joke"))
    }

    @Test
    fun aNameWithAndInItIsOneRequest() {
        assertEquals(Plan.Single, Steps.plan("what is rock and roll"))
        assertEquals(Plan.Single, Steps.plan("pause"))
    }

    @Test
    fun numbersAreTappedOnlyAsTheFirstStep() {
        assertEquals(listOf(LocalCommand.TapNumber(3), LocalCommand.SetVolume(30)), local("tap 3 and volume 30 percent"))
        assertEquals(Plan.Mixed, Steps.plan("show numbers and tap 3"))
    }

    @Test
    fun theFirstFullPlanAmongGuessesWins() {
        val plan = Steps.plan(listOf("play sourav joshi vlog and set volume to fifty jars", "play sourav joshi vlog and set volume to 50"))
        assertEquals(Plan.Local(listOf(LocalCommand.PlayVideo("sourav joshi vlog"), LocalCommand.SetVolume(50))), plan)
    }

    @Test
    fun oneReplyForAllSteps() {
        assertEquals("Volume 50 percent. No ad right now.", StepRunner.summary(listOf("", "Volume 50 percent.", " No ad right now.")))
        assertEquals("Done.", StepRunner.summary(listOf("", "")))
        assertEquals("Okay.", StepRunner.summary(listOf("Okay.", "Okay.")))
    }
}
