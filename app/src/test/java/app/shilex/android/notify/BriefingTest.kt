package app.shilex.android.notify

import app.shilex.android.notify.Briefing.Msg
import app.shilex.android.notify.Briefing.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The briefing acceptance test, with synthetic notifications. */
class BriefingTest {
    @get:Rule val tmp = TemporaryFolder()
    private val wa = "com.whatsapp"
    private val prefs = Briefing.Prefs(apps = setOf(wa, "com.google.android.gm", "com.google.android.apps.messaging"))

    private fun chat(key: String, vararg msgs: Msg, conversation: String = "", title: String = "Mummy") =
        Note(key, wa, "WhatsApp", title, msgs.last().text, msgs.last().atMillis, conversation, msgs.toList())

    private val m1 = Msg("Mummy", "Khana kha liya?", 1_000)
    private val m2 = Msg("Mummy", "Call me when free", 2_000)

    private fun scene() = listOf(
        chat("wa1", m1, m2),
        // Android's group summary repeating the same chat: never counted again.
        Note("wa-summary", wa, "WhatsApp", "WhatsApp", "2 messages from 1 chat", 2_100, groupSummary = true),
        // An update that changes the meaning.
        chat("wa2", Msg("Papa", "Meeting cancelled", 3_000), conversation = "Family", title = "Family"),
        // A hidden preview.
        Note("sms1", "com.google.android.apps.messaging", "Messages", "+91 98xxxx", "New message", 3_500),
        // An OTP: named, never read.
        Note("otp", "com.google.android.apps.messaging", "Messages", "AX-HDFCBK", "Your OTP is 482913. Do not share.", 4_000),
    )

    @Test
    fun countsGroupsAndReportsExactly() {
        val r = Briefing.build(scene(), emptySet(), prefs, locked = false, max = 5)
        val all = r.items.joinToString(" | ") { it.spoken }
        assertTrue(all, all.contains("Mummy: 2 new messages"))
        assertTrue(all, all.contains("Papa said: Meeting cancelled"))
        assertTrue(all, all.contains("the preview is hidden"))
        assertTrue(all, all.contains("security code, not read aloud"))
        assertFalse(all, all.contains("482913"))
        assertFalse(all, all.contains("2 messages from 1 chat")) // the group summary
        assertEquals(1, r.items.count { it.conversation == "Mummy" && it.app == "WhatsApp" && it.units.size == 2 })
    }

    @Test
    fun upToThreeItemsAndPriorityFirst() {
        val r = Briefing.build(scene(), emptySet(), prefs.copy(priorityApps = setOf(wa)), locked = false)
        assertEquals(3, r.items.size)
        assertEquals(1, r.more)
        assertEquals(wa, r.items[0].packageName)
        assertEquals(wa, r.items[1].packageName)
    }

    @Test
    fun aLockedPhoneGetsCountsOnly() {
        val r = Briefing.build(scene(), emptySet(), prefs, locked = true)
        assertTrue(r.items.isEmpty())
        assertTrue(r.intro, r.intro.startsWith("You have 5 new notifications from 2 apps"))
    }

    @Test
    fun theNumberedBriefingDoesNotShiftWhenSomethingArrives() {
        val first = Briefing.build(scene(), emptySet(), prefs, locked = false)
        val second = first.items[1]
        // A new message arrives mid-briefing; a new build would differ, but follow-ups use the spoken list.
        val later = Briefing.build(scene() + chat("wa3", Msg("Rahul", "Hi", 9_000), title = "Rahul"), emptySet(), prefs, locked = false)
        assertFalse(later.items[1] == second && later.items[0] == first.items[0])
        assertEquals(second, first.items[1])
    }

    @Test
    fun newSinceLastBriefingAcrossAppsAndRestarts() {
        val store = Briefed(tmp.root.resolve("briefed.json"))
        // A WhatsApp-only briefing, fully spoken.
        val waOnly = Briefing.build(scene(), store.ids(), prefs, locked = false, onlyApp = wa)
        waOnly.items.forEach { store.mark(it.units.map(Briefing.Unit::id)) }
        // Then all apps: nothing from WhatsApp again.
        val all = Briefing.build(scene(), store.ids(), prefs, locked = false)
        assertTrue(all.items.none { it.packageName == wa })
        // WhatsApp reposts the chat with the two old messages and one new one; JARVIS restarts.
        val m3 = Msg("Mummy", "Aaj late ho jayega", 5_000)
        val restarted = Briefed(tmp.root.resolve("briefed.json"))
        val again = Briefing.build(listOf(chat("wa1", m1, m2, m3)), restarted.ids(), prefs, locked = false, onlyApp = wa)
        assertEquals(1, again.items.single().units.size)
        assertTrue(again.items.single().spoken.contains("Aaj late ho jayega"))
        // The repost refreshed every message's time (seen on the test phone): still only the new one.
        val refreshed = listOf(chat("wa1", m1.copy(atMillis = 50_000), m2.copy(atMillis = 50_001), m3.copy(atMillis = 50_002)))
        assertEquals(listOf("Aaj late ho jayega"), Briefing.build(refreshed, restarted.ids(), prefs, false, wa).items.single().units.map { it.text })
        // A second identical "ok" is new; the first isn't.
        val ok1 = Msg("Mummy", "ok", 60_000)
        restarted.mark(Briefing.units(chat("wa1", ok1)).map { it.id })
        assertEquals(1, Briefing.build(listOf(chat("wa1", ok1, ok1.copy(atMillis = 61_000))), restarted.ids(), prefs, false, wa).items.single().units.size)
        // A plain notification refreshed with a new post time is not new.
        val mail = Note("g1", "com.google.android.gm", "Gmail", "Bank", "Statement ready", 1_000)
        restarted.mark(Briefing.units(mail).map { it.id })
        assertEquals(Briefing.NOTHING_NEW, Briefing.build(listOf(mail.copy(atMillis = 99_000)), restarted.ids(), prefs, false, "com.google.android.gm").intro)
    }

    @Test
    fun aBriefingStoppedHalfwayResumesAtTheFirstUnfinishedItem() {
        val store = Briefed(tmp.root.resolve("b.json"))
        val r = Briefing.build(scene(), store.ids(), prefs, locked = false)
        store.mark(r.items[0].units.map(Briefing.Unit::id)) // only the first item was spoken to the end
        val next = Briefing.build(scene(), store.ids(), prefs, locked = false)
        assertEquals(r.items[1], next.items[0])
    }

    @Test
    fun nothingNewAndUnselectedApps() {
        assertEquals(Briefing.NOTHING_NEW, Briefing.build(scene(), emptySet(), prefs.copy(apps = emptySet()), false).intro)
    }

    @Test
    fun followUpPhrases() {
        assertEquals(BriefingTalk.Ask.Brief(), BriefingTalk.match("Summarize my notifications", false))
        assertEquals(BriefingTalk.Ask.Brief(), BriefingTalk.match("Kya important aaya hai?", false))
        assertEquals(BriefingTalk.Ask.Brief("whatsapp"), BriefingTalk.match("WhatsApp ka summary batao", false))
        assertEquals(BriefingTalk.Ask.Brief(), BriefingTalk.match("Sirf new notifications batao", false))
        assertEquals(BriefingTalk.Ask.ReadNumber(2), BriefingTalk.match("Read the second one", true))
        assertEquals(BriefingTalk.Ask.More("whatsapp"), BriefingTalk.match("Tell me more about WhatsApp", true))
        assertEquals(BriefingTalk.Ask.Repeat, BriefingTalk.match("Repeat", true))
        // Outside a briefing "repeat" or "the second one" are not briefing words.
        assertEquals(null, BriefingTalk.match("Read the second one", false))
    }
}
