package app.shilex.android.control

/** One thing the user can pick by number: a control the app exposes, or a grid cell. */
data class Target(
    val box: Box,
    /** Text or description; only used for the safety check, never logged or sent anywhere. */
    val label: String,
    val viewId: String = "",
    val className: String = "",
    val password: Boolean = false,
) {
    /** What must stay the same for a number to keep meaning this control. Digits are ignored so
     *  a ticking clock or progress bar doesn't count as a new screen; layout and wording do. */
    val key: String
        get() = listOf(
            className.substringAfterLast('.'),
            viewId.substringAfterLast('/'),
            label.replace(Regex("[0-9]"), "").trim().take(KEY_LABEL),
            (box.left / SNAP).toInt(), (box.top / SNAP).toInt(), (box.width / SNAP).toInt(), (box.height / SNAP).toInt(),
        ).joinToString("|")

    private companion object {
        const val SNAP = 8f
        const val KEY_LABEL = 24
    }
}

/**
 * The numbers on screen right now: [targets] by number, for the app [packageName]. [since]: when
 * each number started meaning its target (a number given to something new after the user began
 * speaking is never tapped).
 */
data class LabelSet(
    val packageName: String,
    val targets: Map<Int, Target>,
    val grid: Boolean,
    val signature: String,
    val since: Map<Int, Long> = emptyMap(),
)

/**
 * Pure numbering rules, unit-tested without a phone: reading order, stable numbers while the
 * screen is the same, and the stale check that keeps an old number from tapping something new.
 */
object NumberLabels {
    const val MAX_LABELS = 60

    fun signature(packageName: String, targets: List<Target>, grid: Boolean): String =
        "$packageName#$grid#" + targets.joinToString(";") { it.key }.hashCode()

    /**
     * Numbers [found] controls in reading order (rows top to bottom, then left to right). When
     * most controls are unchanged since [previous], each unchanged control keeps its number and
     * only new ones get new numbers (a changing caption or preview elsewhere doesn't renumber
     * the whole screen). Password fields never get a number.
     */
    fun assign(previous: LabelSet?, packageName: String, found: List<Target>, now: Long = 0): LabelSet {
        val usable = readingOrder(found.filter { !it.password && it.box.width > 0 && it.box.height > 0 }).take(MAX_LABELS)
        val signature = signature(packageName, usable, grid = false)
        if (previous != null && !previous.grid && previous.signature == signature) return previous
        val before = previous?.takeIf { !it.grid && it.packageName == packageName }
        val numberOf = before?.targets?.entries?.associate { (n, t) -> t.key to n }.orEmpty()
        val kept = usable.count { it.key in numberOf }
        if (before == null || kept * 2 < usable.size) {
            return LabelSet(packageName, usable.mapIndexed { i, t -> i + 1 to t }.toMap(), false, signature, usable.indices.associate { it + 1 to now })
        }
        val used = usable.mapNotNull { numberOf[it.key] }.toMutableSet()
        val targets = mutableMapOf<Int, Target>()
        val since = mutableMapOf<Int, Long>()
        var next = 1
        for (t in usable) {
            val old = numberOf[t.key]
            if (old != null) {
                targets[old] = t
                since[old] = before.since[old] ?: 0
                continue
            }
            // A new control gets a number nobody saw a moment ago, while there are some left.
            while (next in used || (next in before.targets && next <= MAX_NUMBER - MAX_LABELS)) next++
            used += next
            targets[next] = t
            since[next] = now
        }
        return LabelSet(packageName, targets.toSortedMap(), false, signature, since)
    }

    /** A numbered grid over the screen for apps that expose no usable controls. */
    fun grid(packageName: String, width: Float, height: Float, top: Float = 0f, now: Long = 0): LabelSet {
        val cols = GRID_COLS
        val rows = Math.round(cols * (height - top) / width).coerceIn(4, 8)
        val cellW = width / cols
        val cellH = (height - top) / rows
        val cells = (0 until rows).flatMap { r ->
            (0 until cols).map { c -> Target(Box(c * cellW, top + r * cellH, cellW, cellH), label = "", className = "grid") }
        }
        return LabelSet(
            packageName, cells.mapIndexed { i, t -> i + 1 to t }.toMap(), grid = true, signature = "grid:$packageName:$cols:$rows",
            since = cells.indices.associate { it + 1 to now },
        )
    }

    enum class Pick { Ok, NotShown, NoSuchNumber, Stale }

    /**
     * Whether [number] may be tapped: numbers are showing, the number exists, it already meant
     * this control when the user started speaking ([heardFrom]), and that control is still on
     * screen unchanged ([currentKeys]; for the grid, the same app). Anything else: refresh and ask again.
     */
    fun check(set: LabelSet?, number: Int, currentPackage: String, currentKeys: Set<String>, heardFrom: Long): Pick {
        if (set == null) return Pick.NotShown
        val target = set.targets[number] ?: return Pick.NoSuchNumber
        return when {
            (set.since[number] ?: 0) > heardFrom -> Pick.Stale
            set.grid -> if (currentPackage == set.packageName) Pick.Ok else Pick.Stale
            target.key !in currentKeys -> Pick.Stale
            else -> Pick.Ok
        }
    }

    const val MAX_NUMBER = 99

    /** Two boxes cover nearly the same area (overlap over 80% of the larger one). */
    fun sameSpot(a: Box, b: Box): Boolean {
        val w = minOf(a.left + a.width, b.left + b.width) - maxOf(a.left, b.left)
        val h = minOf(a.top + a.height, b.top + b.height) - maxOf(a.top, b.top)
        if (w <= 0 || h <= 0) return false
        return w * h > 0.8f * maxOf(a.width * a.height, b.width * b.height)
    }

    /** Rows group controls whose tops are within half a typical row of each other. */
    fun readingOrder(targets: List<Target>): List<Target> {
        val byTop = targets.sortedBy { it.box.top }
        val rows = mutableListOf<MutableList<Target>>()
        for (t in byTop) {
            val row = rows.lastOrNull()
            if (row != null && t.box.top - row.first().box.top < ROW_TOLERANCE) row += t else rows += mutableListOf(t)
        }
        return rows.flatMap { row -> row.sortedBy { it.box.left } }
    }

    private const val GRID_COLS = 4
    private const val ROW_TOLERANCE = 40f
}
