package app.shilex.android.local

import app.shilex.android.wake.WakePhrase

/**
 * Several requests in one sentence ("play Sourav Joshi vlog and set volume to 50", "YouTube kholo
 * phir volume kam karo"). The sentence is split at "and", "then", "aur", "phir", commas…; when
 * every part is a request the phone handles itself, they run in order on the phone. When only
 * some parts are, the whole sentence goes to Gemini, which can do all of them; it must never be
 * squeezed into one local command (a YouTube search for "vlog set volume 50"). Pure; unit-tested.
 */
object Steps {
    sealed interface Plan {
        /** Two or more local commands, in the order said. */
        data class Local(val commands: List<LocalCommand>) : Plan

        /** Several requests, not all local: Gemini's job. */
        data object Mixed : Plan

        /** One request (or a name with "and" in it): the usual single-command path. */
        data object Single : Plan
    }

    /** Splits at the joining words; one part means there was nothing to split. */
    fun split(text: String): List<String> =
        HindiWords.latin(WakePhrase.normalizeHindiName(text)).lowercase()
            .split(JOINS)
            .map { it.trim() }
            .filter { part -> part.split(" ").any { it.isNotBlank() && it !in NOISE } }

    /** The first recogniser alternative that is a full local plan wins; then a mixed one. */
    fun plan(alternatives: List<String>): Plan {
        val plans = alternatives.take(3).map { plan(it) }
        return plans.firstOrNull { it is Plan.Local } ?: plans.firstOrNull() ?: Plan.Single
    }

    fun plan(text: String): Plan {
        val parts = split(text)
        if (parts.size < 2) return Plan.Single
        val matched = parts.map { LocalRouter.match(it) }
        val found = matched.count { it != null }
        return when {
            found == 0 -> Plan.Single // "Tom and Jerry": not several requests at all
            found < parts.size -> Plan.Mixed
            else -> merged(matched.filterNotNull())?.let { Plan.Local(it) } ?: Plan.Mixed
        }
    }

    /**
     * The plan's outline with no words, for the diagnostic log: "PlayVideo + ?3" (?3 = a part of 3 words
     * that is not a phone command). Never logs what the user said.
     */
    fun shape(text: String): String =
        split(text).joinToString(" + ") { part -> LocalRouter.match(part)?.javaClass?.simpleName ?: "?${part.split(" ").size}" }

    /**
     * Tidies the list: "open YouTube and play X" is just "play X" (playing opens YouTube).
     * Null when the steps can't safely run in a row: a number tap must come first (numbers given
     * out after the user spoke are never tapped), and a long list is better left to Gemini.
     */
    private fun merged(commands: List<LocalCommand>): List<LocalCommand>? {
        val out = commands.filterIndexed { i, c ->
            !(c is LocalCommand.OpenApp && c.name.lowercase() == "youtube" && commands.getOrNull(i + 1) is LocalCommand.PlayVideo)
        }
        if (out.drop(1).any { it is LocalCommand.TapNumber || it is LocalCommand.TapLabel || it == LocalCommand.Stop }) return null
        if (out.size > MAX_STEPS) return null
        return out.takeIf { it.isNotEmpty() }
    }

    const val MAX_STEPS = 5

    // "and then" before "and"; "aur phir" before "aur". Commas and full stops split too.
    private val JOINS = Regex("\\s*(?:[,।.;]|\\band then\\b|\\bthen\\b|\\bafter that\\b|\\baur phir\\b|\\baur fir\\b|\\buske baad\\b|\\buske bad\\b|\\bphir\\b|\\bfir\\b|\\band\\b|\\baur\\b|\\balso\\b)\\s*")

    /** A part made only of these words is not a request ("rika, …"). */
    private val NOISE = WakePhrase.NOISE_WORDS + setOf("please", "and", "")
}
