package app.shilex.android.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstructionsStoreTest {
    @Test
    fun playBuildHasNoScreenOperatingInstructions() {
        val full = Instructions.forStore(sample, screenControl = true)
        val play = Instructions.forStore(sample, screenControl = false)
        assertTrue("ui_click" in full)
        assertFalse("ui_click" in play)
        assertFalse("ui tools" in play)
        assertTrue("show numbers" in play)
    }

    private val sample = """
        - Tickets: call book_tickets. If it returns a screen,
          follow its steps there with the ui tools, reading out the shows you see so the
          user can pick. Stop at payment.
        Using apps on the phone (open_app, ui_read, ui_click):
        - act by element number.
        Questions:
        - Answer.
    """.trimIndent()
}
