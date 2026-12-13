package app.shilex.android.local

import app.shilex.android.learn.RoutineKeys
import app.shilex.android.wake.WakePhrase

/**
 * Managing "Learn my routines" by voice, for a user who can't touch the screen: what was learned,
 * why something happened, forgetting, stopping, and teaching a phrase ("when I say number dikhao,
 * show numbers"). Pure; unit-tested.
 */
object RoutineTalk {
    sealed interface Ask {
        data object WhatLearned : Ask
        data object Why : Ask
        data class ForgetApp(val app: String) : Ask
        data object ForgetAll : Ask
        data object StopLearning : Ask
        data object StartLearning : Ask
        data object RoutinesOff : Ask
        data object RoutinesOn : Ask
        /** "When I say [phrase], [command]": read back before saving. */
        data class Teach(val phrase: String, val command: LocalCommand) : Ask
        /** A phrase was offered for something that can't have one (send, call, a tap…). */
        data object TeachRefused : Ask
    }

    fun match(raw: String): Ask? {
        teach(raw)?.let { return it }
        val cleaned = HindiWords.latin(WakePhrase.normalizeHindiName(raw)).lowercase().replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim()
        val s = WakePhrase.stripLeading(cleaned)
        return when {
            WHAT.matches(s) -> Ask.WhatLearned
            WHY.matches(s) -> Ask.Why
            FORGET_ALL.matches(s) -> Ask.ForgetAll
            STOP.matches(s) -> Ask.StopLearning
            START.matches(s) -> Ask.StartLearning
            OFF.matches(s) -> Ask.RoutinesOff
            ON.matches(s) -> Ask.RoutinesOn
            else -> FORGET_APP.matchEntire(s)?.groupValues?.get(1)?.let { Ask.ForgetApp(it.trim()) }
        }
    }

    /**
     * "When I say number dikhao, show numbers" / "jab main bolu number dikhao tab show numbers". With
     * no quotes in recognised speech, the meaning is the shortest ending that is a command a phrase
     * may stand for ([RoutineKeys]); the read-back lets the user correct a wrong split.
     */
    fun teach(raw: String): Ask? {
        // Commas mark the split when the recogniser wrote them: keep them as a word of their own.
        val s = HindiWords.latin(WakePhrase.normalizeHindiName(raw)).lowercase().replace(",", " , ").replace(Regex("[^\\p{L}\\p{N}, ]"), " ").replace(Regex("\\s+"), " ").trim()
        val rest = TEACH.matchEntire(s.replace(LEAD_COMMA, "\$1"))?.groupValues?.get(1)?.trim() ?: return null
        val words = rest.split(" ")
        // An explicit split ("…, show numbers", "… then scroll up", "… tab peeche jao") wins.
        val joint = words.indexOfFirst { it == "," || it in SPLITTERS }
        if (joint > 0) return judge(words.take(joint), words.drop(joint + 1).filter { it != "," })
        // Otherwise the shortest ending of two or more words that is a command, then one word.
        val sizes = (2 until words.size) + listOf(1)
        for (k in sizes) {
            if (LocalRouter.match(words.takeLast(k).joinToString(" ")) != null) return judge(words.dropLast(k), words.takeLast(k))
        }
        return Ask.TeachRefused
    }

    private fun judge(phraseWords: List<String>, meaningWords: List<String>): Ask {
        val phrase = phraseWords.filter { it != "," }.dropLastWhile { it in JOINERS }.joinToString(" ")
        val command = LocalRouter.match(meaningWords.joinToString(" "))
        if (phrase.isEmpty() || command == null || RoutineKeys.key(command) == null) return Ask.TeachRefused
        return Ask.Teach(phrase, command)
    }

    private val LEAD_COMMA = Regex("^((?:(?:hey|hi|ok|okay|hello) )?(?:(?:${WakePhrase.NAME_PATTERN})(?: ai)? )?)?, ?")
    private val TEACH = Regex("^(?:(?:hey|hi|ok|okay|hello) )?(?:(?:${WakePhrase.NAME_PATTERN})(?: ai)? )?(?:when i say|when i saying|when i said|whenever i say|if i say|when i tell you|jab (?:main|mai|me|mein) (?:bolu|bolun|bolta hoon|kahu|kahun)) (.+)$")
    private val SPLITTERS = setOf("then", "tab", "matlab", "means")
    private val JOINERS = setOf("then", "tab", "to", "it", "means", "matlab", "that", "you", "should")
    private val WHAT = Regex("^(what have you learned about me|what have you learnt about me|what did you learn|what do you know about me|what have you learned|tumne kya seekha|kya seekha)$")
    private val WHY = Regex("^(why did you show (the )?numbers|why (the )?numbers|why did you do that|numbers kyun dikhaye|kyun dikhaya)$")
    private val FORGET_APP = Regex("^forget (?:my |the )?([a-z ]+?) routines?$")
    private val FORGET_ALL = Regex("^(forget everything you learned|forget everything you learnt|forget everything|delete (all )?(my )?learned data|delete everything you learned|sab bhool jao)$")
    private val STOP = Regex("^(stop learning|don t learn|dont learn|learning band karo|seekhna band karo)$")
    private val START = Regex("^(start learning|learn my routines|seekhna shuru karo)$")
    private val OFF = Regex("^(turn off (my )?routines|disable (my )?routines|routines off|routines band karo)$")
    private val ON = Regex("^(turn on (my )?routines|enable (my )?routines|routines on|routines chalu karo)$")

    /** "show the numbers when you open YouTube through me". */
    fun describe(app: String, action: String) = "${RoutineKeys.describe(action)} when you open ${app.replaceFirstChar(Char::uppercase)} through me"
}
