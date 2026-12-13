package app.shilex.android.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class NumberLabelsTest {
    private fun t(x: Float, y: Float, label: String, password: Boolean = false) = Target(Box(x, y, 200f, 100f), label, password = password)

    @Test
    fun readingOrderAndNoPasswords() {
        val set = NumberLabels.assign(null, "app", listOf(t(500f, 0f, "B"), t(0f, 10f, "A"), t(0f, 300f, "C"), t(0f, 600f, "pin", password = true)))
        assertEquals(listOf("A", "B", "C"), set.targets.values.map { it.label })
        assertFalse(set.targets.values.any { it.password })
    }

    @Test
    fun sameScreenKeepsNumbers() {
        val first = NumberLabels.assign(null, "app", listOf(t(0f, 0f, "Play 0:01"), t(0f, 200f, "Next")))
        // A ticking time inside a label is the same screen.
        val again = NumberLabels.assign(first, "app", listOf(t(0f, 0f, "Play 0:02"), t(0f, 200f, "Next")))
        assertSame(first, again)
    }

    private fun keys(vararg targets: Target) = targets.map { it.key }.toSet()

    @Test
    fun staleNumbersNeverTap() {
        val like = t(0f, 0f, "Like")
        val share = t(0f, 200f, "Share")
        val set = NumberLabels.assign(null, "app", listOf(like, share), now = 100)
        assertEquals(NumberLabels.Pick.Ok, NumberLabels.check(set, 1, "app", keys(like, share), heardFrom = 200))
        // Numbers put up after the user started speaking.
        assertEquals(NumberLabels.Pick.Stale, NumberLabels.check(set, 1, "app", keys(like, share), heardFrom = 50))
        // The control moved (scrolled) or is gone.
        assertEquals(NumberLabels.Pick.Stale, NumberLabels.check(set, 1, "app", keys(t(0f, 100f, "Like"), share), 200))
        assertEquals(NumberLabels.Pick.NoSuchNumber, NumberLabels.check(set, 9, "app", keys(like, share), 200))
        assertEquals(NumberLabels.Pick.NotShown, NumberLabels.check(null, 1, "app", emptySet(), 0))
    }

    @Test
    fun aChangingPreviewDoesNotBreakOtherNumbers() {
        // Seen on the test phone: a YouTube search with an auto-playing preview whose caption
        // changes every second made every pick "stale".
        val back = t(0f, 0f, "Navigate up")
        val ad = t(0f, 200f, "ChatGPT")
        val video = t(0f, 800f, "you need to try Nod")
        val first = NumberLabels.assign(null, "yt", listOf(back, ad, t(0f, 500f, "Composeo, it's gonna"), video), now = 100)
        val captionChanged = listOf(back, ad, t(0f, 500f, "try and learn you a bit"), video)
        val next = NumberLabels.assign(first, "yt", captionChanged, now = 300)
        // Unchanged controls keep their numbers; the changed one gets a new number.
        assertEquals(first.targets.filterValues { it == video }.keys, next.targets.filterValues { it == video }.keys)
        val videoNumber = next.targets.entries.first { it.value == video }.key
        val previewNumber = next.targets.entries.first { it.value.label.startsWith("try") }.key
        assertEquals(NumberLabels.Pick.Ok, NumberLabels.check(next, videoNumber, "yt", keys(*captionChanged.toTypedArray()), heardFrom = 200))
        // The preview's new number appeared after the user began speaking: never tapped.
        assertEquals(NumberLabels.Pick.Stale, NumberLabels.check(next, previewNumber, "yt", keys(*captionChanged.toTypedArray()), heardFrom = 200))
        assertFalse(previewNumber == 3) // the old preview number isn't reused right away
    }

    @Test
    fun aNewScreenIsNumberedAfresh() {
        val first = NumberLabels.assign(null, "app", listOf(t(0f, 0f, "A"), t(0f, 200f, "B"), t(0f, 400f, "C")), now = 1)
        val other = NumberLabels.assign(first, "app", listOf(t(0f, 0f, "X"), t(0f, 200f, "Y"), t(0f, 400f, "C")), now = 5)
        assertEquals(listOf(1, 2, 3), other.targets.keys.toList())
        assertEquals(listOf("X", "Y", "C"), other.targets.values.map { it.label })
    }

    @Test
    fun gridCoversTheScreen() {
        val grid = NumberLabels.grid("app", 1080f, 2340f, top = 80f)
        assertEquals(true, grid.grid)
        assertEquals(1080f, grid.targets.values.filter { it.box.top == 80f }.sumOf { it.box.width.toDouble() }.toFloat(), 0.5f)
        assertEquals(NumberLabels.Pick.Stale, NumberLabels.check(grid, 1, "otherapp", emptySet(), 1))
        assertEquals(NumberLabels.Pick.Ok, NumberLabels.check(grid, 1, "app", emptySet(), 1))
    }

    @Test
    fun oneNumberPerSpot() {
        assertEquals(true, NumberLabels.sameSpot(Box(0f, 0f, 200f, 100f), Box(4f, 2f, 196f, 98f)))
        assertEquals(false, NumberLabels.sameSpot(Box(0f, 0f, 1000f, 600f), Box(500f, 400f, 300f, 100f))) // a button inside a card
        assertEquals(false, NumberLabels.sameSpot(Box(0f, 0f, 200f, 100f), Box(300f, 0f, 200f, 100f)))
    }
}
