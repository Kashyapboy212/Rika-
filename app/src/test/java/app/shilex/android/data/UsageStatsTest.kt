package app.shilex.android.data

import app.shilex.android.data.UsageStats.Allowlist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageStatsTest {
    @Test
    fun onlyAllowlistedNamesAndValuesLeave() {
        val clean = Allowlist.clean(
            Allowlist.COMMAND_DONE,
            mapOf("command" to "Back", "engine" to "local", "result" to "ok", "duration" to "under_2s", "text" to "call mom", "contact" to "Mom"),
        )
        assertEquals(mapOf("command" to "Back", "engine" to "local", "result" to "ok", "duration" to "under_2s"), clean)
        assertEquals(emptyMap<String, String>(), Allowlist.clean(Allowlist.COMMAND_DONE, mapOf("command" to "Send hello to Ravi")))
        assertNull(Allowlist.clean("screen_text", mapOf("x" to "y")))
    }

    @Test
    fun appNamesAndTimesAreCoarse() {
        assertEquals("Open app", Allowlist.command("Open WhatsApp"))
        assertEquals("Other", Allowlist.command("Something private"))
        assertEquals("2_5s", Allowlist.duration(3_200))
        assertEquals("over_60s", Allowlist.duration(90_000))
    }
}
