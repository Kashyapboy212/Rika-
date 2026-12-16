package app.shilex.android.local

/**
 * How long RIKA AI waits for the next command after "Rika" (Settings: 15, 20, 30, 60 s or
 * never). The interval runs only while RIKA AI is ready and the user is silent: it pauses when
 * speech begins and stays paused while the command is handled and answered; listening then
 * reopens with a fresh interval. When the speech engine ends a request on its own (silence), it
 * is re-armed in the same interval. Repeated engine failures back off and finally give up, so it
 * never loops fast. Pure (the clock is passed in); unit-tested.
 */
class ListenWindow(private val limitMs: () -> Long, private val clock: () -> Long) {
    sealed interface Next {
        data class Rearm(val afterMs: Long) : Next
        data object Expire : Next
        data object GiveUp : Next
    }

    private var deadline = 0L
    private var spoke = false
    private var failures = 0

    /** Ready to hear: a [fresh] interval after a command, else the one still running. */
    fun ready(fresh: Boolean, overrideLimitMs: Long? = null) {
        val configured = limitMs()
        val limit = if (configured > 0 && overrideLimitMs != null) minOf(configured, overrideLimitMs) else configured
        if (fresh || spoke || deadline == 0L) deadline = if (limit > 0) clock() + limit else 0L
        spoke = false
    }

    /** The user began to speak: the interval is paused until listening reopens. */
    fun speechStarted() {
        spoke = true
    }

    /** A command was heard: engine failures are forgiven. */
    fun heard() {
        failures = 0
    }

    /** Milliseconds left in this interval, or null when it never ends. */
    fun remainingMs(): Long? = if (limitMs() > 0) (deadline - clock()).coerceAtLeast(0) else null

    /** The engine ended a request with nothing understood. */
    fun nothingHeard(): Next = when {
        spoke -> Next.Rearm(REARM_MS) // they said something unclear: a fresh try
        limitMs() > 0 && clock() >= deadline -> Next.Expire
        else -> Next.Rearm(REARM_MS)
    }

    /** Background conversation was heard and ignored: never extend the remaining window. */
    fun ignoredSpeech(): Next {
        spoke = false
        return if (limitMs() > 0 && clock() >= deadline) Next.Expire else Next.Rearm(REARM_MS)
    }

    /** The engine failed (microphone taken, busy). */
    fun failed(): Next {
        failures++
        if (failures > MAX_FAILURES) return Next.GiveUp
        if (limitMs() > 0 && clock() >= deadline) return Next.Expire
        return Next.Rearm(BACKOFF_MS shl (failures - 1).coerceAtMost(4))
    }

    companion object {
        const val REARM_MS = 250L
        const val BACKOFF_MS = 1_000L
        const val MAX_FAILURES = 4

        /** The choices offered in Settings, in seconds; 0 means never. */
        val CHOICES = listOf(8, 12, 15, 20, 30, 0)
        const val DEFAULT_SECONDS = 8
        const val FOLLOW_UP_SECONDS = 5
    }
}
