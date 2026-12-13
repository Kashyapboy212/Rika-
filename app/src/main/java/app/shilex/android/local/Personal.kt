package app.shilex.android.local

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import app.shilex.android.Diag
import app.shilex.android.data.Settings
import app.shilex.android.learn.RoutineKeys
import app.shilex.android.learn.Routines

/**
 * "Learn my routines" inside a local turn ([LocalTurn]): watches the user's own successful
 * commands (only while learning is on and JARVIS is listening), asks one question at a natural
 * pause, runs approved routines, and answers questions about them. JARVIS's own automatic actions
 * are never observed, so it can't teach itself. Every action still goes through [LocalActions]
 * and so through the action policy.
 */
class Personal(private val context: Context, private val main: Handler, private val actions: LocalActions) {
    private val settings = Settings(context)
    private val book get() = Routines.get(context)
    private var session = 0L
    private var previous: LocalCommand? = null
    private var unmatched: Pair<String, Long>? = null // in memory only, until the user confirms
    private var question: Question? = null
    private var lastAuto: Pair<Routines.Routine, Long>? = null

    private sealed interface Question {
        data class Routine(val routine: Routines.Routine) : Question
        data class Phrase(val phrase: String, val command: LocalCommand) : Question
    }

    /** "Rika": a new session for counting. */
    fun newSession() {
        session = SystemClock.elapsedRealtime()
        previous = null
        unmatched = null
        question = null
    }

    /** The answer to a pending question, or a routine/teaching request: the reply, or null. */
    fun before(texts: List<String>): String? {
        question?.let { q ->
            question = null
            answer(texts.firstOrNull().orEmpty(), q)?.let { return it }
        }
        val ask = texts.firstNotNullOfOrNull(RoutineTalk::match) ?: return null
        return manage(ask)
    }

    fun alias(texts: List<String>): LocalCommand? = if (settings.routinesOn) book.alias(texts) else null

    /** Nothing matched: remembered briefly in case the user now says it another way. */
    fun missed(text: String) {
        if (settings.routinesLearning) unmatched = text to SystemClock.elapsedRealtime()
    }

    /**
     * A user command succeeded: count it, run an approved routine, and maybe ask one question.
     * Returns words to add to the reply.
     */
    fun after(command: LocalCommand, ok: Boolean): String? {
        // "Show numbers" counts only if numbers really appeared (a refused or empty screen doesn't).
        val worked = ok && (command != LocalCommand.ShowNumbers || app.shilex.android.control.ControlService.instance?.numbers?.showing == true)
        if (!worked) return null.also { unmatched = null }
        val prior = previous
        previous = command
        if (command is LocalCommand.OpenApp && settings.routinesOn) book.after(command.name)?.let(::runRoutine)
        if (!settings.routinesLearning) return null
        book.observe(session, prior, command)
        // Said another way after a miss: offer to remember the first words.
        unmatched?.let { (text, at) ->
            unmatched = null
            if (SystemClock.elapsedRealtime() - at < CORRECTION_MS && RoutineKeys.key(command) != null && text.split(" ").size <= 6) {
                question = Question.Phrase(text, command)
                return "Should I remember that \"$text\" means ${RoutineKeys.describe(RoutineKeys.key(command)!!)}?"
            }
        }
        if (prior is LocalCommand.OpenApp && command == LocalCommand.ShowNumbers) {
            book.suggestion(prior.name)?.let { routine ->
                book.asked(routine)
                question = Question.Routine(routine)
                return "You often ask for numbers after opening ${prior.name.replaceFirstChar(Char::uppercase)}. " +
                    "Show them automatically next time? Say yes, no, or don't ask again."
            }
        }
        return null
    }

    private fun runRoutine(routine: Routines.Routine) {
        val command = RoutineKeys.command(routine.action) ?: return
        Diag.i("routine: ${routine.action} after opening an app")
        lastAuto = routine to SystemClock.elapsedRealtime()
        // The app needs a moment to draw; then the same path as the spoken command (and its policy).
        main.postDelayed({ actions.run(command) }, ROUTINE_DELAY_MS)
    }

    private fun answer(said: String, q: Question): String? {
        val never = NEVER.matches(said.lowercase().trim().replace(Regex("[^a-z ]"), ""))
        return when {
            q is Question.Routine && never -> "Okay, I won't ask about that again.".also { book.decline(q.routine) }
            YesNo.yes(said) -> when (q) {
                is Question.Routine -> "Done. I'll ${RoutineTalk.describe(q.routine.app, q.routine.action)}.".also { book.approve(q.routine) }
                is Question.Phrase -> if (book.teach(q.phrase, q.command)) "Okay, I'll remember \"${q.phrase}\"." else "I can't remember that one."
            }
            YesNo.no(said) || never -> "Okay."
            else -> null // not an answer: no change, and the words are handled as a new request
        }
    }

    private fun manage(ask: RoutineTalk.Ask): String = when (ask) {
        RoutineTalk.Ask.WhatLearned -> describe()
        RoutineTalk.Ask.Why -> lastAuto?.takeIf { SystemClock.elapsedRealtime() - it.second < WHY_MS }?.first
            ?.let { "Because you asked me to ${RoutineTalk.describe(it.app, it.action)}. Say forget my ${it.app} routine to stop it." }
            ?: "I didn't do anything by myself just now."
        is RoutineTalk.Ask.ForgetApp -> if (ask.app in setOf("my", "all", "the")) {
            book.routines().map { it.app }.distinct().sumOf { book.forgetApp(it) }.let { "Forgot $it routine${if (it == 1) "" else "s"}." }
        } else {
            val n = book.forgetApp(ask.app)
            if (n == 0) "I have no ${ask.app} routine." else "Forgot your ${ask.app} routine."
        }
        RoutineTalk.Ask.ForgetAll -> "Forgot everything I learned about your routines and phrases.".also { book.forgetAll() }
        RoutineTalk.Ask.StopLearning -> "I've stopped learning. Routines you approved still work; say turn off my routines to stop them.".also { settings.routinesLearning = false }
        RoutineTalk.Ask.StartLearning -> "I'll learn your routines on this phone, and ask before I do anything new.".also { settings.routinesLearning = true }
        RoutineTalk.Ask.RoutinesOff -> "Routines are off. I'll remember them until you say forget.".also { settings.routinesOn = false }
        RoutineTalk.Ask.RoutinesOn -> "Routines are on.".also { settings.routinesOn = true }
        is RoutineTalk.Ask.Teach -> {
            question = Question.Phrase(ask.phrase, ask.command)
            "When you say \"${ask.phrase}\", I'll ${RoutineKeys.describe(RoutineKeys.key(ask.command)!!)}. Is that right?"
        }
        RoutineTalk.Ask.TeachRefused -> "I can only learn phrases for things like show numbers, go back or the flashlight, never for sending, calling, paying or tapping."
    }

    private fun describe(): String {
        val routines = book.routines()
        val phrases = book.aliases()
        val parts = mutableListOf<String>()
        parts += if (routines.isEmpty()) "No routines yet." else "Routines: " + routines.joinToString("; ") { RoutineTalk.describe(it.app, it.action) } + "."
        parts += if (phrases.isEmpty()) "No phrases of your own." else "Your phrases: " + phrases.entries.joinToString("; ") { "\"${it.key}\" means ${RoutineKeys.describe(it.value)}" } + "."
        parts += if (settings.routinesLearning) "Learning is on." else "Learning is off."
        return parts.joinToString(" ")
    }

    private companion object {
        const val CORRECTION_MS = 20_000L
        const val WHY_MS = 5 * 60_000L
        const val ROUTINE_DELAY_MS = 2_500L
        val NEVER = Regex("^(dont ask again|do not ask again|never|never ask|phir mat puchna|mat puchna|dobara mat puchna)$")
    }
}
