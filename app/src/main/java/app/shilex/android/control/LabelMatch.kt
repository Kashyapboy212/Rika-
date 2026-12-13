package app.shilex.android.control

/**
 * "Tap Subscribe": which visible controls the spoken label means. Exact label first, then a
 * label that starts with the spoken words, then one that contains them as whole words; the first
 * tier with any match wins. More than one match is ambiguous: the user picks by number, JARVIS
 * never guesses. Pure; unit-tested.
 */
object LabelMatch {
    /** Indexes into [labels] that [spoken] means, best tier only. */
    fun find(spoken: String, labels: List<String>): List<Int> {
        val want = norm(spoken)
        if (want.isEmpty()) return emptyList()
        val all = labels.map(::norm)
        val tiers = listOf<(String) -> Boolean>(
            { it == want },
            { it.startsWith("$want ") },
            { " $it ".contains(" $want ") },
        )
        for (tier in tiers) {
            val hits = all.indices.filter { all[it].isNotEmpty() && tier(all[it]) }
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }

    /** Lower case letters and digits, single spaces; "button" and "tab" carry no meaning here. */
    fun norm(text: String): String =
        text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\b(button|tab)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
}
